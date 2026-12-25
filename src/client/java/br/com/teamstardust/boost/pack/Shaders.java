package br.com.teamstardust.boost.pack;

import br.com.teamstardust.boost.StardustBoost;
import br.com.teamstardust.boost.mixin.CommandEncoderAccessor;
import br.com.teamstardust.boost.shaders.ShaderPack;
import br.com.teamstardust.boost.shaders.ShaderPrograms;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.systems.RenderPassBackend;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Properties;
import java.util.function.Supplier;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/** Entrada do suporte a shader packs: carrega o pacote configurado e liga os ganchos do quadro. */
public final class Shaders {
	private static final Path PACK = configured();
	/** Fontes das variantes, lidas pelo ShaderManager do jogo (também depois de recarregar recursos). */
	private static final Map<Identifier, String[]> SOURCES = new HashMap<>();
	private static PackRuntime runtime;
	/** Lido pelas threads de compilação de chunk: os vértices saem no formato estendido. */
	private static volatile boolean active;
	/** Entre o começo do mundo e o último composite do quadro. */
	private static boolean world;
	private static boolean dirty = true, failed;
	private static String dimension;
	private static final Matrix4f projection = new Matrix4f();

	private Shaders() {}

	private static Path configured() {
		String value = System.getProperty("stardust.shaderpack");
		Path config = FabricLoader.getInstance().getConfigDir().resolve("stardust-boost.properties");
		if (value == null && Files.isRegularFile(config)) {
			Properties properties = new Properties();
			try (Reader reader = Files.newBufferedReader(config)) {
				properties.load(reader);
			} catch (IOException e) {
				StardustBoost.LOGGER.warn("Não foi possível ler {}: {}", config, e.toString());
			}
			value = properties.getProperty("shaderpack");
		}
		if (value == null || value.isBlank()) return null;
		// nome solto é um arquivo de shaderpacks/
		return FabricLoader.getInstance().getGameDir().resolve("shaderpacks").resolve(value.trim());
	}

	public static boolean configuredPack() {
		return PACK != null;
	}

	public static boolean active() {
		return active;
	}

	public static boolean inWorld() {
		return world;
	}

	public static String source(Identifier id, ShaderType type) {
		String[] source = SOURCES.get(id);
		return source == null ? null : source[type == ShaderType.VERTEX ? 0 : 1];
	}

	public static void reload() {
		if (PACK != null) dirty = true;
	}

	/** No fim de cada quadro, fora de qualquer passe: carrega, recarrega ou solta o pacote. */
	public static void frame(Minecraft mc) {
		if (PACK == null) return;
		world = false;
		if (mc.level == null) {
			close();
			dirty = true;
			return;
		}
		if (failed) {
			failed = false;
			close();
			mc.levelRenderer.allChanged();
			return;
		}
		String current = mc.level.dimension().identifier().toString();
		if (!mc.isGameLoadFinished() || !dirty && current.equals(dimension)) return;
		dirty = false;
		dimension = current;
		boolean was = active;
		close();
		load(current);
		if (was || active) mc.levelRenderer.allChanged();
	}

	private static void load(String current) {
		ShaderPack pack = null;
		try {
			var device = RenderSystem.getDevice();
			if (!br.com.teamstardust.boost.TerrainRenderer.supported()) throw new IOException("a GPU não tem desenho indireto");
			pack = ShaderPack.open(PACK);
			// versões fixas: OpenGL e Vulkan precisam escolher os mesmos caminhos do pacote
			var environment = new ShaderPrograms.Environment(260102, 460, 460, "LINUX", word(device.getVendor()), "GEFORCE");
			runtime = new PackRuntime(pack, pack.folder(current), environment, SOURCES);
			active = true;
			StardustBoost.LOGGER.info("Shader pack ativo: {} ({})", PACK.getFileName(), current);
		} catch (Exception e) {
			StardustBoost.LOGGER.warn("Shader pack {} não carregado; visual normal. {}", PACK, e.getMessage(), e);
			try {
				if (pack != null) pack.close();
			} catch (IOException ignored) {
			}
			SOURCES.clear();
		}
	}

	private static String word(String vendor) {
		String upper = vendor.toUpperCase(java.util.Locale.ROOT);
		for (String known : new String[] {"NVIDIA", "AMD", "ATI", "INTEL"}) if (upper.contains(known)) return known;
		return upper.contains("ADVANCED MICRO") ? "AMD" : "OTHER";
	}

	private static void close() {
		active = false;
		if (runtime == null) return;
		runtime.close();
		runtime = null;
		SOURCES.clear();
	}

	/** Um erro no meio do quadro desliga o pacote no fim dele. */
	static void fail(String what, Exception e) {
		StardustBoost.LOGGER.warn("Shader pack desligado ({}): {}", what, e.getMessage(), e);
		failed = true;
	}

	// ---- quadro ----

	public static void projection(Matrix4fc matrix) {
		projection.set(matrix);
	}

	public static void beginWorld(CameraRenderState camera, SkyRenderState sky, float partialTick) {
		if (runtime == null || failed) return;
		try {
			runtime.begin(camera, sky, projection, partialTick, Minecraft.getInstance().getMainRenderTarget());
			world = true;
		} catch (RuntimeException e) {
			fail("começo do quadro", e);
		}
	}

	public static void beforeTranslucent() {
		if (world) runtime.beforeTranslucent(Minecraft.getInstance().getMainRenderTarget());
	}

	public static void beforeHand() {
		if (world) runtime.beforeHand(Minecraft.getInstance().getMainRenderTarget());
	}

	public static void endWorld() {
		if (!world) return;
		world = false;
		runtime.end(Minecraft.getInstance().getMainRenderTarget());
	}

	/** @return o passe nos alvos do pacote, ou nulo para seguir o caminho do jogo */
	public static RenderPassBackend redirect(CommandEncoderBackend encoder, Supplier<String> label, GpuTextureView color, GpuTextureView depth,
			OptionalDouble clearDepth) {
		if (!world) return null;
		RenderTarget main = Minecraft.getInstance().getMainRenderTarget();
		if (color.texture() != main.getColorTexture()) return null;
		if (depth != null && clearDepth.isPresent()) encoder.clearDepthTexture(depth.texture(), clearDepth.getAsDouble());
		return new PackPass(runtime.geometryPass(label.get(), depth), runtime, main);
	}

	static CommandEncoderBackend encoder() {
		return ((CommandEncoderAccessor) RenderSystem.getDevice().createCommandEncoder()).stardust$backend();
	}

	/** Anexos que um pipeline escreve, um bit cada. */
	public static int writes(RenderPipeline pipeline) {
		return runtime == null ? 1 : runtime.writes(pipeline);
	}
}
