package br.com.teamstardust.boost;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.ScissorState;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.renderer.DynamicUniforms;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.blockentity.AbstractSignRenderer;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.CeilingHangingSignBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * O texto parado das placas num buffer de vértices por seção, refeito só quando muda: o jogo mede, monta e transforma os glifos a cada quadro.
 * Brilhante, ofuscado e fontes que não são de arquivo continuam no jogo.
 */
public final class SignTexts {
	private static final Identifier TEXT = Identifier.withDefaultNamespace("core/rendertype_text");
	private static final Identifier INTENSITY = Identifier.withDefaultNamespace("core/rendertype_text_intensity");
	private static final Identifier OWN_TEXT = Identifier.fromNamespaceAndPath("stardust-boost", "core/sign_text");
	private static final Identifier OWN_INTENSITY = Identifier.fromNamespaceAndPath("stardust-boost", "core/sign_text_intensity");
	private static final Pattern DECLARATION = Pattern.compile("\\bin\\s+vec3\\s+Position\\s*;");
	private static final Pattern OFFSET = Pattern.compile("\\bvec3\\s+ModelOffset\\s*;");
	private static final Pattern POSITION = Pattern.compile("\\bPosition\\b");
	/** O mesmo limite com que o jogo desenha entidades de bloco. */
	private static final double DISTANCE = 64;

	private record Batch(RenderType type, GpuBuffer buffer, int indexCount) {}

	private record Shown(Texts texts, int x, int y, int z) {}

	private static final AtomicInteger VERSION = new AtomicInteger();
	private static volatile int fonts;
	/** Falha no nosso shader ou um tipo de desenho desconhecido: todo texto volta para o jogo até a próxima recarga. */
	private static volatile boolean broken;
	private static final ConcurrentLinkedQueue<GpuBuffer> RETIRED = new ConcurrentLinkedQueue<>();
	private static final List<Shown> FRAME = new ArrayList<>();
	private static final Map<RenderPipeline, RenderPipeline> PIPELINES = new HashMap<>();

	private SignTexts() {}

	/** As placas de uma malha e o que foi montado delas. */
	public static final class Texts {
		private final SignBlockEntity[] signs;
		private SignText[] seen;
		private int seenVersion, seenFonts;
		private boolean seenFiltered;
		private List<Batch> batches = List.of();
		private boolean closed;

		public Texts(List<SignBlockEntity> signs) {
			this.signs = signs.toArray(SignBlockEntity[]::new);
		}

		/** Pode vir da thread de compilação: os buffers só são fechados na de renderização. */
		public synchronized void close() {
			if (closed) return;
			closed = true;
			// a lista fica: o quadro já coletado ainda pode desenhar, e nada é fechado antes do próximo
			for (Batch batch : batches) RETIRED.add(batch.buffer);
		}

		private synchronized boolean closed() {
			return closed;
		}

		private synchronized void update(int x, int y, int z, boolean filtered) {
			int version = VERSION.get(), font = fonts;
			if (closed || seen != null && version == seenVersion && font == seenFonts && filtered == seenFiltered) return;
			SignText[] now = new SignText[signs.length * 2];
			for (int i = 0; i < signs.length; i++) {
				now[i * 2] = signs[i].getFrontText();
				now[i * 2 + 1] = signs[i].getBackText();
			}
			boolean same = seen != null && font == seenFonts && filtered == seenFiltered && Arrays.equals(now, seen);
			seen = now;
			seenVersion = version;
			seenFonts = font;
			seenFiltered = filtered;
			if (same) return;
			for (Batch batch : batches) batch.buffer.close();
			batches = build(signs, x, y, z, filtered);
		}
	}

	static boolean enabled() {
		return StardustBoost.texts && !broken;
	}

	/** Se o jogo precisa escrever esta placa: há texto e o mod não o monta. */
	public static boolean gameDraws(SignBlockEntity sign) {
		for (SignText text : new SignText[] {sign.getFrontText(), sign.getBackText()}) {
			boolean written = false, special = text.hasGlowingText();
			for (boolean filtered : new boolean[] {false, true}) {
				for (Component line : text.getMessages(filtered)) {
					if (line.getString().isEmpty()) continue;
					written = true;
					special |= special(line);
				}
			}
			if (written && (special || !enabled())) return true;
		}
		return false;
	}

	/** Ofuscado muda a cada quadro; fontes de sprite ou de jogador podem trocar de imagem sozinhas. */
	static boolean special(Component line) {
		return line.visit((style, s) -> !s.isEmpty() && (style.isObfuscated() || s.contains("\u00a7k") || s.contains("\u00a7K")
			|| !(style.getFont() instanceof FontDescription.Resource)) ? Optional.of(true) : Optional.empty(), Style.EMPTY).isPresent();
	}

	public static void changed() {
		VERSION.incrementAndGet();
	}

	public static void fontsChanged() {
		fonts++;
		changed();
	}

	public static void reload() {
		broken = false;
		PIPELINES.clear();
	}

	/** Uma vez por quadro e por tick, na thread de renderização. */
	static void drain() {
		for (GpuBuffer buffer; (buffer = RETIRED.poll()) != null;) buffer.close();
	}

	public static void begin() {
		FRAME.clear();
		drain();
	}

	public static void add(Texts texts, SectionRenderDispatcher.RenderSection section, Vec3 camera) {
		if (texts == null || texts.closed()) return;
		var origin = section.getRenderOrigin();
		double x = Math.max(0, Math.max(origin.getX() - camera.x, camera.x - origin.getX() - 16));
		double y = Math.max(0, Math.max(origin.getY() - camera.y, camera.y - origin.getY() - 16));
		double z = Math.max(0, Math.max(origin.getZ() - camera.z, camera.z - origin.getZ() - 16));
		if (x * x + y * y + z * z > DISTANCE * DISTANCE || section.getVisibility(Util.getMillis()) < 0.3F) return;
		FRAME.add(new Shown(texts, origin.getX(), origin.getY(), origin.getZ()));
	}

	/** @return o shader do jogo de que este é derivado, ou nulo se o id não é nosso */
	public static Identifier gameShader(Identifier id) {
		return OWN_TEXT.equals(id) ? TEXT : OWN_INTENSITY.equals(id) ? INTENSITY : null;
	}

	/** Os vértices são relativos à seção. @return null se o fonte não tiver o formato esperado */
	public static String derive(String source) {
		Matcher declaration = DECLARATION.matcher(source);
		if (!declaration.find() || !OFFSET.matcher(source.substring(0, declaration.start())).find()) return null;
		String body = source.substring(declaration.end());
		Matcher position = POSITION.matcher(body);
		if (!position.find() || body.contains("ModelOffset")) return null;
		return source.substring(0, declaration.end()) + position.replaceAll("(Position + ModelOffset)");
	}

	/** @return nulo se o tipo não usa o shader de texto do jogo ou o nosso não compila */
	private static RenderPipeline pipeline(RenderType type) {
		RenderPipeline game = type.pipeline();
		RenderPipeline own = PIPELINES.get(game);
		if (own != null) return own;
		Identifier shader = game.getVertexShader();
		if (!shader.equals(game.getFragmentShader()) || !shader.equals(TEXT) && !shader.equals(INTENSITY)) return null;
		Identifier ownShader = shader.equals(TEXT) ? OWN_TEXT : OWN_INTENSITY;
		// o RenderPipeline não tem toBuilder
		var builder = RenderPipeline.builder()
			.withLocation(Identifier.fromNamespaceAndPath("stardust-boost", "pipeline/sign/" + game.getLocation().getPath()))
			.withVertexShader(ownShader)
			.withFragmentShader(ownShader)
			.withVertexFormat(game.getVertexFormat(), game.getVertexFormatMode())
			.withColorTargetState(game.getColorTargetState())
			.withDepthStencilState(Optional.ofNullable(game.getDepthStencilState()))
			.withPolygonMode(game.getPolygonMode())
			.withCull(game.isCull());
		game.getShaderDefines().flags().forEach(builder::withShaderDefine);
		game.getShaderDefines().values().forEach((key, value) -> {
			if (value.contains(".")) builder.withShaderDefine(key, Float.parseFloat(value));
			else builder.withShaderDefine(key, Integer.parseInt(value));
		});
		game.getSamplers().forEach(builder::withSampler);
		for (var uniform : game.getUniforms()) {
			if (uniform.textureFormat() == null) builder.withUniform(uniform.name(), uniform.type());
			else builder.withUniform(uniform.name(), uniform.type(), uniform.textureFormat());
		}
		own = builder.build();
		// não é registrado como estático: falha de compilação ali aborta o carregamento de recursos
		if (!RenderSystem.getDevice().precompilePipeline(own, null).isValid()) return null;
		PIPELINES.put(game, own);
		return own;
	}

	private static void breakDown(RenderType type) {
		if (broken) return;
		broken = true;
		StardustBoost.LOGGER.warn("Texto pronto das placas indisponível para {}; usando o do jogo.", type);
		StaticModels.refresh();
	}

	/** Fora de qualquer passe: glifos novos são enviados para a textura aqui. */
	private static List<Batch> build(SignBlockEntity[] signs, int originX, int originY, int originZ, boolean filtered) {
		Font font = Minecraft.getInstance().font;
		Map<RenderType, BufferBuilder> builders = new LinkedHashMap<>();
		List<ByteBufferBuilder> memory = new ArrayList<>();
		List<Batch> batches = new ArrayList<>();
		try {
			for (SignBlockEntity sign : signs) {
				var level = sign.getLevel();
				if (level == null) continue;
				var pos = sign.getBlockPos();
				BlockState state = sign.getBlockState();
				var transformations = StaticModels.transformations(state,
					state.getBlock() instanceof CeilingHangingSignBlock || state.getBlock() instanceof WallHangingSignBlock);
				int light = LevelRenderer.getLightCoords(level, pos);
				for (boolean front : new boolean[] {true, false}) {
					SignText text = sign.getText(front);
					var at = front ? transformations.frontText() : transformations.backText();
					Matrix4f pose = new Matrix4f().translation(pos.getX() - originX, pos.getY() - originY, pos.getZ() - originZ).mul(at.getMatrix());
					FormattedCharSequence[] lines = text.getRenderMessages(filtered, line -> {
						var split = font.split(line, sign.getMaxTextLineWidth());
						return split.isEmpty() ? FormattedCharSequence.EMPTY : split.get(0);
					});
					var visitor = new Font.GlyphVisitor() {
						@Override
						public void acceptGlyph(TextRenderable.Styled glyph) {
							render(glyph);
						}

						@Override
						public void acceptEffect(TextRenderable effect) {
							render(effect);
						}

						private void render(TextRenderable glyph) {
							RenderType type = glyph.renderType(Font.DisplayMode.POLYGON_OFFSET);
							if (pipeline(type) == null) {
								breakDown(type);
								return;
							}
							BufferBuilder builder = builders.computeIfAbsent(type, t -> {
								var bytes = new ByteBufferBuilder(t.bufferSize());
								memory.add(bytes);
								return new BufferBuilder(bytes, t.mode(), t.format());
							});
							glyph.render(pose, builder, light, false);
						}
					};
					int color = AbstractSignRenderer.getDarkColor(text);
					int height = sign.getTextLineHeight(), midpoint = 4 * height / 2;
					for (int i = 0; i < lines.length; i++) {
						if (lines[i] == FormattedCharSequence.EMPTY) continue;
						float x = -font.width(lines[i]) / 2;
						font.prepareText(lines[i], x, i * height - midpoint, color, false, false, 0).visit(visitor);
					}
				}
			}
			builders.forEach((type, builder) -> {
				try (MeshData mesh = builder.build()) {
					if (mesh == null) return;
					GpuBuffer buffer = RenderSystem.getDevice().createBuffer(() -> "Stardust sign text", GpuBuffer.USAGE_VERTEX, mesh.vertexBuffer());
					batches.add(new Batch(type, buffer, mesh.drawState().indexCount()));
				}
			});
		} finally {
			memory.forEach(ByteBufferBuilder::close);
		}
		return batches;
	}

	/** No passe principal, antes das translúcidas. */
	public static void render(Vec3 camera) {
		if (FRAME.isEmpty()) return;
		boolean filtered = Minecraft.getInstance().isTextFilteringEnabled();
		List<Shown> drawn = new ArrayList<>();
		List<DynamicUniforms.Transform> transforms = new ArrayList<>();
		int largest = 0;
		// visíveis vêm de perto para longe
		for (int i = FRAME.size() - 1; i >= 0; i--) {
			Shown shown = FRAME.get(i);
			shown.texts.update(shown.x, shown.y, shown.z, filtered);
			if (shown.texts.batches.isEmpty()) continue;
			drawn.add(shown);
			transforms.add(new DynamicUniforms.Transform(RenderSystem.getModelViewMatrix(), new Vector4f(1, 1, 1, 1),
				new Vector3f((float) (shown.x - camera.x), (float) (shown.y - camera.y), (float) (shown.z - camera.z)), new Matrix4f()));
			for (Batch batch : shown.texts.batches) largest = Math.max(largest, batch.indexCount);
		}
		FRAME.clear();
		if (drawn.isEmpty()) return;

		var quads = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
		GpuBuffer indices = quads.getBuffer(largest);
		GpuBufferSlice[] uniforms = RenderSystem.getDynamicUniforms().writeTransforms(transforms.toArray(DynamicUniforms.Transform[]::new));
		// o mesmo alvo de RenderType.draw
		RenderTarget target = drawn.get(0).texts.batches.get(0).type.outputTarget().getRenderTarget();
		GpuTextureView color = RenderSystem.outputColorTextureOverride != null ? RenderSystem.outputColorTextureOverride : target.getColorTextureView();
		GpuTextureView depth = !target.useDepth ? null
			: RenderSystem.outputDepthTextureOverride != null ? RenderSystem.outputDepthTextureOverride : target.getDepthTextureView();

		try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(() -> "Stardust sign text",
				color, OptionalInt.empty(), depth, OptionalDouble.empty())) {
			ScissorState scissor = RenderSystem.getScissorStateForRenderTypeDraws();
			if (scissor.enabled()) pass.enableScissor(scissor.x(), scissor.y(), scissor.width(), scissor.height());
			RenderSystem.bindDefaultUniforms(pass);
			pass.setIndexBuffer(indices, quads.type());
			Map<RenderType, Map<String, RenderSetup.TextureAndSampler>> textures = new HashMap<>();
			RenderType bound = null;
			for (int i = 0; i < drawn.size(); i++) {
				pass.setUniform("DynamicTransforms", uniforms[i]);
				for (Batch batch : drawn.get(i).texts.batches) {
					if (batch.type != bound) {
						bound = batch.type;
						RenderPipeline pipeline = pipeline(bound);
						if (pipeline == null) {
							bound = null;
							continue;
						}
						pass.setPipeline(pipeline);
						textures.computeIfAbsent(bound, type -> type.state.getTextures())
							.forEach((name, texture) -> pass.bindTexture(name, texture.textureView(), texture.sampler()));
					}
					pass.setVertexBuffer(0, batch.buffer);
					pass.drawIndexed(0, 0, batch.indexCount, 1);
				}
			}
		}
	}
}
