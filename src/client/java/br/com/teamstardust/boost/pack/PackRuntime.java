package br.com.teamstardust.boost.pack;

import br.com.teamstardust.boost.StardustBoost;
import br.com.teamstardust.boost.shaders.ShaderPack;
import br.com.teamstardust.boost.shaders.ShaderPrograms;
import br.com.teamstardust.boost.shaders.ShaderTranslator;
import br.com.teamstardust.boost.vulkan.ShaderCompiler;
import br.com.teamstardust.boost.vulkan.VulkanPackBackend;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderPassBackend;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.resources.Identifier;
import org.joml.Matrix4fc;
import org.lwjgl.system.MemoryUtil;

/** Um shader pack carregado para uma dimensão: alvos, programas, variantes por desenho do jogo e os passes de tela. */
final class PackRuntime implements AutoCloseable {
	private static final List<String> ALIASES = List.of("gcolor", "gdepth", "gnormal", "composite", "gaux1", "gaux2", "gaux3", "gaux4");
	/** Cadeia de reserva do formato: quem falta usa o da direita. */
	private static final Map<String, String> FALLBACK = Map.ofEntries(
		Map.entry("textured", "basic"), Map.entry("textured_lit", "textured"), Map.entry("skybasic", "basic"), Map.entry("skytextured", "textured"),
		Map.entry("clouds", "textured"), Map.entry("terrain", "textured_lit"), Map.entry("damagedblock", "terrain"), Map.entry("block", "terrain"),
		Map.entry("beaconbeam", "textured"), Map.entry("entities", "textured_lit"), Map.entry("armor_glint", "textured"),
		Map.entry("spidereyes", "textured"), Map.entry("hand", "textured_lit"), Map.entry("weather", "textured_lit"), Map.entry("water", "terrain"),
		Map.entry("hand_water", "hand"), Map.entry("line", "basic"));
	private static final Pattern SAMPLER = Pattern.compile("\\buniform\\s+([iu]?sampler\\w+)\\s+(\\w+)");
	private static final Pattern OUTPUT = Pattern.compile("layout\\(location = (\\d+)\\) out");
	private static final Set<String> RESERVED = Set.of("Position", "Color", "UV0", "UV1", "UV2", "Normal", "LineWidth");
	private static final Identifier SHADERS = Identifier.fromNamespaceAndPath("stardust-boost", "pack");
	private static int serial;

	/** Um programa traduzido e ligado ao estado de um desenho. */
	static final class Variant {
		RenderPipeline pipeline;
		List<ShaderTranslator.Field> fields;
		Map<String, String> defaults;
		GpuBuffer block;
		ByteBuffer data;
		/** nome → é sampler2DShadow */
		final Map<String, Boolean> samplers = new LinkedHashMap<>();
		String stage;
		int renderStage, writes = 1;
		/** só nos passes de tela: colortex de cada anexo e os que pedem mipmaps */
		List<Integer> targets;
		final List<Integer> mipmapped = new ArrayList<>();
	}

	private static final class Target {
		final GpuTexture[] textures = new GpuTexture[2];
		final GpuTextureView[] full = new GpuTextureView[2], base = new GpuTextureView[2];
		/** uma vista por nível, para gerar os mipmaps */
		final GpuTextureView[][] levels = new GpuTextureView[2][];
		PixelFormat format = PixelFormat.RGBA8;
		boolean clear = true, mipmaps;
		int clearColor, current;
	}

	/** Média de todos os texels de cada bloco, também nos tamanhos ímpares: os pacotes tiram a exposição do último nível. */
	private static final String[] DOWNSAMPLE = {
		"#version 330 core\nin vec3 Position;\nin vec2 UV0;\nvoid main() { gl_Position = vec4(Position.xy * 2.0 - 1.0, 0.0, 1.0); }\n",
		"""
		#version 330 core
		uniform sampler2D source;
		out vec4 color;
		void main() {
			ivec2 size = textureSize(source, 0);
			vec2 scale = vec2(size) / vec2(max(size / 2, ivec2(1)));
			vec2 a = floor(gl_FragCoord.xy) * scale, b = a + scale;
			vec4 sum = vec4(0.0);
			for (int y = int(a.y); y < min(int(ceil(b.y)), size.y); y++) {
				for (int x = int(a.x); x < min(int(ceil(b.x)), size.x); x++) {
					vec2 covered = min(b, vec2(x + 1, y + 1)) - max(a, vec2(x, y));
					sum += texelFetch(source, ivec2(x, y), 0) * covered.x * covered.y;
				}
			}
			color = sum / (scale.x * scale.y);
		}
		"""};
	private RenderPipeline downsample;

	/** Uma variante que desenha o jogo, ou {@code null} para manter o shader dele; {@code skip} não desenha nada. */
	record Draw(Variant variant, boolean skip) {}

	private static final Draw KEEP = new Draw(null, false), SKIP = new Draw(null, true);

	private final ShaderPack pack;
	private final ShaderPrograms.Sources sources;
	private final PackUniforms uniforms;
	final PackBackend backend;
	private final Map<String, String> constants = new LinkedHashMap<>();
	private final Map<RenderPipeline, Draw> world = new IdentityHashMap<>(), hand = new IdentityHashMap<>();
	private final List<Variant> variants = new ArrayList<>(), prepare = new ArrayList<>(), deferred = new ArrayList<>(), composite = new ArrayList<>();
	private final Map<String, GpuTextureView> custom = new LinkedHashMap<>();
	private final List<GpuTexture> owned = new ArrayList<>();
	private final List<GpuTextureView> ownedViews = new ArrayList<>();
	private final Target[] targets = new Target[16];
	/** colortex dos anexos do passe de geometria; o primeiro é o do gbuffers_basic */
	private final List<Integer> attachments = new ArrayList<>();
	private final Set<Integer> sampledByGeometry = new LinkedHashSet<>(), snapshots = new LinkedHashSet<>();
	private final Map<Identifier, String[]> shaderSources;
	private final GpuSampler linear, nearest, repeat, compare;
	private final GpuTextureView noise, white, black, flatNormal, shadowDepth;
	private final GpuBuffer triangle;
	private GpuTexture depthOpaque, depthNoHand;
	private GpuTextureView depthOpaqueView, depthNoHandView;
	private int width, height;
	private boolean handPhase, translucentDone;

	PackRuntime(ShaderPack pack, String folder, ShaderPrograms.Environment environment, Map<Identifier, String[]> shaderSources)
			throws IOException, ShaderCompiler.Failure {
		this.pack = pack;
		this.shaderSources = shaderSources;
		sources = ShaderPrograms.sources(pack, folder, environment, Map.of());
		if (sources.programs().keySet().stream().noneMatch(n -> n.startsWith("gbuffers_"))) throw new IOException("o pacote não tem gbuffers_*");
		sources.programs().values().forEach(s -> constants.putAll(s.constants()));
		uniforms = new PackUniforms(sources.properties(), number("sunPathRotation", 0), number("shadowDistance", 160));
		TerrainFormat.ids(new BlockIds(sources.blocks()));
		var device = RenderSystem.getDevice();
		backend = device.getBackendName().equals("Vulkan") ? VulkanPackBackend.create() : new GlPackBackend();
		linear = sampler(AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR);
		nearest = sampler(AddressMode.CLAMP_TO_EDGE, FilterMode.NEAREST);
		repeat = sampler(AddressMode.REPEAT, FilterMode.LINEAR);
		compare = backend.compareSampler();
		white = solid(-1);
		black = solid(0);
		flatNormal = solid(0xFF8080FF);
		GpuTexture lit = texture("shadow", TextureFormat.DEPTH32, 1, 1);
		device.createCommandEncoder().clearDepthTexture(lit, 1);
		shadowDepth = view(lit);
		noise = noise((int) number("noiseTextureResolution", 256));
		ByteBuffer vertices = MemoryUtil.memAlloc(60).order(ByteOrder.nativeOrder());
		// um triângulo que cobre a tela: posição e uv de 0 a 2
		for (float[] v : new float[][] {{0, 0}, {2, 0}, {0, 2}}) vertices.putFloat(v[0]).putFloat(v[1]).putFloat(0).putFloat(v[0]).putFloat(v[1]);
		triangle = device.createBuffer(() -> "Stardust fullscreen", GpuBuffer.USAGE_VERTEX, vertices.flip());
		MemoryUtil.memFree(vertices);
		try {
			customTextures();
			Identifier id = SHADERS.withSuffix("/" + serial++);
			shaderSources.put(id, DOWNSAMPLE);
			downsample = RenderPipeline.builder().withLocation(id).withVertexShader(id).withFragmentShader(id).withSampler("source")
				.withCull(false).withVertexFormat(DefaultVertexFormat.POSITION_TEX, VertexFormat.Mode.TRIANGLES).build();
			if (!device.precompilePipeline(downsample, null).isValid()) throw new IOException("o shader de mipmap não compilou");
			programs();
		} catch (IOException | RuntimeException e) {
			close(); // o que já foi alocado não pode ficar para trás
			throw e;
		}
	}

	private float number(String name, float fallback) {
		String value = constants.get(name);
		try {
			return value == null ? fallback : Float.parseFloat(value);
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	// ---- programas ----

	private void programs() throws IOException {
		if (resolve("basic") != null) attachments.addAll(outputs("gbuffers_basic"));
		for (var entry : sources.programs().entrySet()) {
			if (!entry.getKey().startsWith("gbuffers_")) continue;
			for (int target : outputs(entry.getKey())) if (!attachments.contains(target) && attachments.size() < 8) attachments.add(target);
		}
		for (int n : attachments) target(n);
		// cada programa que o jogo vai usar é compilado agora: erro aparece na carga, não no meio do mundo
		for (String name : sources.programs().keySet()) {
			if (!name.startsWith("gbuffers_")) continue;
			RenderPipeline sample = name.matches("gbuffers_(terrain|water)") ? RenderPipelines.SOLID_TERRAIN : RenderPipelines.ENTITY_SOLID;
			geometry(name, sample);
		}
		for (String name : sources.programs().keySet().stream().sorted(Comparator.comparingInt(PackRuntime::order)).toList()) {
			if (name.matches("prepare\\d*")) prepare.add(fullscreen(name, "prepare"));
			else if (name.matches("deferred\\d*")) deferred.add(fullscreen(name, "deferred"));
			else if (name.matches("composite\\d*|final")) composite.add(fullscreen(name, "composite"));
		}
		if (composite.isEmpty() || composite.getLast().targets != null) throw new IOException("o pacote não tem o programa final");
	}

	private static int order(String name) {
		if (name.equals("final")) return 1000;
		String digits = name.replaceAll("\\D", "");
		return digits.isEmpty() ? 0 : Integer.parseInt(digits);
	}

	/** Os colortex que o programa declara escrever. */
	private List<Integer> outputs(String name) {
		var source = sources.programs().get(name);
		if (source == null) return List.of();
		Matcher marker = Pattern.compile("\\bstardust_(DRAWBUFFERS|RENDERTARGETS)_(\\w+)").matcher(source.fragment());
		List<Integer> out = List.of(0);
		while (marker.find()) {
			out = marker.group(1).equals("DRAWBUFFERS") ? marker.group(2).replace("_", "").chars().map(c -> c - '0').boxed().toList()
				: Pattern.compile("_").splitAsStream(marker.group(2)).map(Integer::parseInt).toList();
		}
		return out;
	}

	private String resolve(String program) {
		while (program != null && !sources.programs().containsKey("gbuffers_" + program)) program = FALLBACK.get(program);
		return program == null ? null : "gbuffers_" + program;
	}

	private static int colortex(String sampler) {
		if (sampler.startsWith("colortex")) {
			String n = sampler.substring("colortex".length());
			return n.matches("\\d|1[0-5]") ? Integer.parseInt(n) : -1;
		}
		return ALIASES.indexOf(sampler);
	}

	private Target target(int n) {
		if (targets[n] == null) {
			Target t = targets[n] = new Target();
			String format = constants.get("colortex" + n + "Format");
			if (format == null && n < ALIASES.size()) format = constants.get(ALIASES.get(n) + "Format");
			if (format != null) {
				try {
					t.format = PixelFormat.valueOf(format);
				} catch (IllegalArgumentException e) {
					StardustBoost.LOGGER.warn("Shader pack: formato {} do colortex{} sem suporte; usando RGBA8", format, n);
				}
			}
			t.clear = !"false".equals(constants.getOrDefault("colortex" + n + "Clear", n < ALIASES.size() ? constants.get(ALIASES.get(n) + "Clear") : null));
			t.mipmaps = "true".equals(constants.get("colortex" + n + "MipmapEnabled"))
				|| n < ALIASES.size() && "true".equals(constants.get(ALIASES.get(n) + "MipmapEnabled"));
			t.clearColor = n == 1 ? -1 : 0;
		}
		return targets[n];
	}

	private void samplers(Variant variant, ShaderTranslator.Program program) {
		for (String source : new String[] {program.vertex(), program.fragment()}) {
			Matcher m = SAMPLER.matcher(source);
			while (m.find()) variant.samplers.put(m.group(2), m.group(1).endsWith("Shadow"));
		}
		for (String sampler : variant.samplers.keySet()) {
			int n = colortex(sampler);
			if (n >= 0 && !custom.containsKey(variant.stage + "." + n)) target(n);
		}
	}

	private RenderPipeline pipeline(ShaderTranslator.Program program, Variant variant, VertexFormat format, VertexFormat.Mode mode,
			RenderPipeline like) {
		Identifier id = SHADERS.withSuffix("/" + serial++);
		shaderSources.put(id, new String[] {program.vertex(), program.fragment()});
		var builder = RenderPipeline.builder().withLocation(id).withVertexShader(id).withFragmentShader(id).withVertexFormat(format, mode);
		if (like != null) {
			builder.withColorTargetState(like.getColorTargetState()).withCull(like.isCull()).withPolygonMode(like.getPolygonMode());
			if (like.getDepthStencilState() != null) builder.withDepthStencilState(like.getDepthStencilState());
			like.getUniforms().forEach(u -> {
				if (u.textureFormat() == null) builder.withUniform(u.name(), u.type());
				else builder.withUniform(u.name(), u.type(), u.textureFormat());
			});
		} else {
			builder.withCull(false);
		}
		if (!program.uniforms().isEmpty()) builder.withUniform("stardust_Uniforms", UniformType.UNIFORM_BUFFER);
		// o que o jogo liga sozinho (Sampler0, Sampler2) tem outro nome no pacote
		variant.samplers.keySet().forEach(builder::withSampler);
		RenderPipeline pipeline = builder.build();
		if (!RenderSystem.getDevice().precompilePipeline(pipeline, null).isValid()) throw new IllegalStateException("não compilou (ver o log acima)");
		return pipeline;
	}

	private void finish(Variant variant, ShaderTranslator.Program program) {
		variant.fields = program.uniforms();
		variant.defaults = program.defaults();
		if (!variant.fields.isEmpty()) {
			variant.data = MemoryUtil.memCalloc(Math.max(program.uniformsSize(), 16));
			fill(variant);
			variant.block = RenderSystem.getDevice().createBuffer(() -> "Stardust pack uniforms",
				GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, variant.data.duplicate());
		}
		variants.add(variant);
	}

	private void fill(Variant variant) {
		variant.data.order(ByteOrder.nativeOrder());
		uniforms.write(variant.data, variant.fields, variant.defaults, variant.renderStage);
	}

	/** O programa do pacote no lugar do shader de {@code like}. */
	private Variant geometry(String name, RenderPipeline like) {
		var source = sources.programs().get(name);
		boolean terrain = like.getLocation().getPath().endsWith("_terrain");
		VertexFormat format = terrain ? TerrainFormat.FORMAT : like.getVertexFormat();
		var names = format.getElementAttributeNames();
		Map<String, String> defines = new LinkedHashMap<>();
		StringBuilder blocks = new StringBuilder("layout(std140) uniform Projection { mat4 stardust_ProjMat; };\n");
		StringBuilder inputs = new StringBuilder("in vec3 Position;\n");
		defines.put("stardust_Position", "Position");
		defines.put("stardust_ProjMat", "stardust_ProjMat");
		defines.put("stardust_ModelViewMat", "stardust_ModelViewMat");
		defines.put("stardust_NormalMat", "mat3(stardust_ModelViewMat)");
		String modulator = "";
		if (terrain) {
			blocks.append("layout(std140) uniform ChunkSection { mat4 stardust_ModelViewMat; float stardust_v; ivec2 stardust_s; ivec3 stardust_p; };\n")
				.append("layout(std140) uniform Globals { ivec3 stardust_CameraBlock; vec3 stardust_CameraOffset; };\n");
			inputs.append("layout(location = 10) in ivec4 stardust_Section;\n");
			defines.put("stardust_ChunkOffset", "(vec3(stardust_Section.xyz - stardust_CameraBlock) + stardust_CameraOffset)");
		} else {
			blocks.append("layout(std140) uniform DynamicTransforms { mat4 stardust_ModelViewMat; vec4 stardust_ColorModulator; "
				+ "vec3 stardust_ModelOffset; mat4 stardust_TextureMat; };\n");
			defines.put("stardust_Position", "(Position + stardust_ModelOffset)");
			defines.put("stardust_ChunkOffset", "vec3(0.0)");
			modulator = "stardust_ColorModulator";
		}
		if (names.contains("Color")) {
			inputs.append("in vec4 Color;\n");
			defines.put("stardust_Color", modulator.isEmpty() ? "Color" : "(Color * " + modulator + ")");
		} else {
			defines.put("stardust_Color", modulator.isEmpty() ? "vec4(1.0)" : modulator);
		}
		if (names.contains("UV0")) {
			inputs.append("in vec2 UV0;\n");
			defines.put("stardust_UV0", !terrain && like.getShaderDefines().flags().contains("APPLY_TEXTURE_MATRIX")
				? "(stardust_TextureMat * vec4(UV0, 0.0, 1.0)).xy" : "UV0");
		} else {
			defines.put("stardust_UV0", "vec2(0.0)");
		}
		if (names.contains("UV2")) {
			inputs.append("in ivec2 UV2;\n");
			defines.put("stardust_UV2", "vec2(UV2)");
		} else {
			defines.put("stardust_UV2", "vec2(240.0)");
		}
		if (names.contains("Normal")) {
			inputs.append("in vec3 Normal;\n");
			defines.put("stardust_Normal", "Normal");
		} else {
			defines.put("stardust_Normal", "vec3(0.0, 1.0, 0.0)");
		}

		int[] locations = new int[16];
		for (int n = 0; n < locations.length; n++) locations[n] = attachments.indexOf(n);
		String cutout = like.getShaderDefines().values().get("ALPHA_CUTOUT");
		String path = like.getLocation().getPath();
		float alpha = cutout != null ? Float.parseFloat(cutout) : path.matches(".*(particle|weather|text).*") ? 0.1f : -1;
		var game = new ShaderTranslator.Game(blocks.toString(), inputs.toString(), defines, RESERVED, locations, alpha);
		var program = ShaderTranslator.translate(terrain ? ShaderTranslator.Geometry.TERRAIN : ShaderTranslator.Geometry.ENTITY,
			source.vertex(), source.fragment(), game);

		Variant variant = new Variant();
		variant.stage = "gbuffers";
		variant.renderStage = renderStage(path);
		variant.writes = 0;
		Matcher out = OUTPUT.matcher(program.fragment());
		while (out.find()) variant.writes |= 1 << Integer.parseInt(out.group(1));
		samplers(variant, program);
		for (String sampler : variant.samplers.keySet()) if (colortex(sampler) >= 0) sampledByGeometry.add(colortex(sampler));
		try {
			variant.pipeline = pipeline(program, variant, format, like.getVertexFormatMode(), like);
		} catch (RuntimeException e) {
			throw new IllegalStateException(name + ": " + e.getMessage(), e);
		}
		finish(variant, program);
		return variant;
	}

	/** Os números de {@code MC_RENDER_STAGE_*}. */
	private static int renderStage(String path) {
		String p = path.substring(path.lastIndexOf('/') + 1);
		return switch (p) {
			case "sky" -> 1;
			case "sunrise_sunset" -> 2;
			case "celestial" -> 4;
			case "stars" -> 6;
			case "solid_terrain" -> 8;
			case "cutout_terrain" -> 10;
			case "crumbling" -> 13;
			case "lines", "lines_translucent", "secondary_block_outline" -> 14;
			case "translucent_terrain" -> 17;
			case "opaque_particle", "translucent_particle" -> 19;
			case "clouds", "flat_clouds" -> 20;
			case "weather_depth_write", "weather_no_depth_write" -> 21;
			case "world_border" -> 22;
			default -> p.startsWith("entity") || p.startsWith("armor") || p.startsWith("item") ? 11 : 0;
		};
	}

	private Variant fullscreen(String name, String stage) throws IOException {
		var source = sources.programs().get(name);
		var game = new ShaderTranslator.Game("", "in vec3 Position;\nin vec2 UV0;\n",
			Map.of("stardust_Position", "Position", "stardust_UV0", "UV0"), RESERVED, null, -1);
		var program = ShaderTranslator.translate(ShaderTranslator.Geometry.FULLSCREEN, source.vertex(), source.fragment(), game);
		Variant variant = new Variant();
		variant.stage = stage;
		samplers(variant, program);
		if (!name.equals("final")) {
			variant.targets = outputs(name);
			variant.targets.forEach(this::target);
			variant.writes = (1 << variant.targets.size()) - 1;
		}
		source.constants().forEach((constant, value) -> {
			if (constant.endsWith("MipmapEnabled") && value.equals("true")) {
				int n = colortex(constant.substring(0, constant.length() - "MipmapEnabled".length()));
				if (n >= 0) variant.mipmapped.add(n);
			}
		});
		try {
			variant.pipeline = pipeline(program, variant, DefaultVertexFormat.POSITION_TEX, VertexFormat.Mode.TRIANGLES, null);
		} catch (RuntimeException e) {
			throw new IOException(name + ": " + e.getMessage(), e);
		}
		finish(variant, program);
		return variant;
	}

	/** O programa do pacote para um pipeline do jogo, pelo nome dele. */
	Draw draw(RenderPipeline like) {
		return (handPhase ? hand : world).computeIfAbsent(like, p -> {
			String path = p.getLocation().getPath().substring(p.getLocation().getPath().lastIndexOf('/') + 1);
			if (path.matches("clouds|flat_clouds") && "off".equals(sources.properties().get("clouds"))) return SKIP;
			// sem vértices, ou um efeito que o gbuffers não reproduz: o shader do jogo escreve no primeiro anexo
			if (p.getVertexFormat().getVertexSize() == 0 || path.matches("end_portal|end_gateway|water_mask|dragon_rays_depth|wireframe|clouds|flat_clouds")
					|| !p.getLocation().getNamespace().equals("minecraft") && !p.getLocation().getNamespace().equals("stardust-boost")) return KEEP;
			String program = resolve(program(path, handPhase));
			if (program == null) return KEEP;
			try {
				return new Draw(geometry(program, p), false);
			} catch (RuntimeException e) {
				Shaders.fail(program, e);
				return KEEP;
			}
		});
	}

	static String program(String path, boolean hand) {
		if (path.matches("solid_terrain|cutout_terrain")) return "terrain";
		if (path.equals("translucent_terrain")) return "water";
		if (path.equals("glint")) return "armor_glint";
		if (hand) return path.contains("translucent") ? "hand_water" : "hand";
		if (path.matches("(solid|cutout|translucent)_block")) return "block";
		if (path.matches("eyes|entity_translucent_emissive")) return "spidereyes";
		if (path.matches("(entity|armor|item)_.*|banner_pattern|end_crystal_beam|breeze_wind|energy_swirl")) return "entities";
		if (path.startsWith("beacon_beam")) return "beaconbeam";
		if (path.equals("crumbling")) return "damagedblock";
		if (path.endsWith("_particle")) return "textured_lit";
		if (path.startsWith("weather")) return "weather";
		if (path.matches("sky|stars|sunrise_sunset")) return "skybasic";
		if (path.matches("celestial|end_sky")) return "skytextured";
		if (path.startsWith("lines") || path.equals("secondary_block_outline")) return "line";
		if (path.startsWith("text") || path.equals("world_border")) return "textured_lit";
		return "basic";
	}

	// ---- quadro ----

	void begin(CameraRenderState camera, SkyRenderState sky, Matrix4fc projection, float partialTick, RenderTarget main) {
		if (main.width != width || main.height != height) resize(main.width, main.height);
		handPhase = translucentDone = false;
		uniforms.update(Minecraft.getInstance(), camera, sky, projection, partialTick, width, height);
		var encoder = RenderSystem.getDevice().createCommandEncoder();
		for (Variant v : variants) {
			if (v.block == null) continue;
			fill(v);
			encoder.writeToBuffer(v.block.slice(), v.data.duplicate());
		}
		var fog = camera.fogData.color;
		for (int n = 0; n < targets.length; n++) {
			Target t = targets[n];
			if (t == null || !t.clear) continue;
			int color = n == 0 ? 0xFF000000 | (int) (fog.x * 255) << 16 | (int) (fog.y * 255) << 8 | (int) (fog.z * 255) : t.clearColor;
			encoder.clearColorTexture(t.textures[t.current], color);
		}
		run(prepare, main);
		snapshot();
	}

	/** Antes dos translúcidos: a profundidade sem eles e os passes deferred. */
	void beforeTranslucent(RenderTarget main) {
		if (translucentDone) return;
		translucentDone = true;
		copyDepth(main, depthOpaque);
		run(deferred, main);
		snapshot();
	}

	void beforeHand(RenderTarget main) {
		beforeTranslucent(main);
		copyDepth(main, depthNoHand);
		handPhase = true;
	}

	void end(RenderTarget main) {
		run(composite, main);
		handPhase = false;
	}

	private void copyDepth(RenderTarget main, GpuTexture to) {
		RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(main.getDepthTexture(), to, 0, 0, 0, 0, 0, width, height);
	}

	/** Um passe de geometria não pode ler o alvo em que escreve: lê a cópia tirada no começo da fase. */
	private void snapshot() {
		snapshots.clear();
		var encoder = RenderSystem.getDevice().createCommandEncoder();
		for (int n : sampledByGeometry) {
			if (!attachments.contains(n)) continue;
			Target t = targets[n];
			encoder.copyTextureToTexture(t.textures[t.current], t.textures[1 - t.current], 0, 0, 0, 0, 0, width, height);
			snapshots.add(n);
		}
	}

	/** O passe do jogo, nos alvos do pacote. */
	RenderPassBackend geometryPass(String label, GpuTextureView depth) {
		GpuTextureView[] colors = new GpuTextureView[attachments.size()];
		for (int i = 0; i < colors.length; i++) {
			Target t = targets[attachments.get(i)];
			colors[i] = t.base[t.current];
		}
		return backend.pass(Shaders.encoder(), label, colors, depth);
	}

	private void run(List<Variant> passes, RenderTarget main) {
		for (Variant v : passes) {
			for (int n : v.mipmapped) mipmaps(target(n));
			GpuTextureView[] colors;
			if (v.targets == null) {
				colors = new GpuTextureView[] {main.getColorTextureView()};
			} else {
				colors = new GpuTextureView[v.targets.size()];
				for (int i = 0; i < colors.length; i++) {
					Target t = target(v.targets.get(i));
					colors[i] = t.base[1 - t.current];
				}
			}
			RenderPassBackend pass = backend.pass(Shaders.encoder(), v.pipeline.getLocation().toString(), colors, null);
			try {
				pass.setPipeline(v.pipeline);
				if (v.block != null) pass.setUniform("stardust_Uniforms", v.block);
				v.samplers.forEach((name, shadow) -> bind(pass, v, name, shadow, Map.of(), main));
				pass.setVertexBuffer(0, triangle);
				pass.draw(0, 3);
			} finally {
				pass.close();
			}
			if (v.targets != null) for (int n : v.targets) target(n).current ^= 1;
		}
	}

	private void mipmaps(Target t) {
		GpuTextureView[] levels = t.levels[t.current];
		for (int level = 1; level < levels.length; level++) {
			RenderPassBackend pass = backend.pass(Shaders.encoder(), "Stardust mipmap", new GpuTextureView[] {levels[level]}, null);
			try {
				pass.setPipeline(downsample);
				pass.bindTexture("source", levels[level - 1], nearest);
				pass.setVertexBuffer(0, triangle);
				pass.draw(0, 3);
			} finally {
				pass.close();
			}
		}
	}

	record Bound(GpuTextureView view, GpuSampler sampler) {}

	/** @param game o que o desenho do jogo ligou: Sampler0 (textura) e Sampler2 (lightmap) */
	void bind(RenderPassBackend pass, Variant variant, String name, boolean shadow, Map<String, Bound> game, RenderTarget main) {
		boolean geometry = variant.stage.equals("gbuffers");
		int n = colortex(name);
		GpuTextureView view = custom.get(variant.stage + "." + (n >= 0 ? n : name));
		GpuSampler sampler = repeat;
		if (view == null) {
			sampler = linear;
			if (n >= 0) {
				Target t = target(n);
				int side = geometry && snapshots.contains(n) ? 1 - t.current : t.current;
				view = variant.mipmapped.contains(n) ? t.full[side] : t.base[side];
			} else if (shadow) {
				view = shadowDepth;
				sampler = compare;
			} else if (name.startsWith("shadowtex") || name.equals("shadow") || name.equals("watershadow")) {
				view = shadowDepth;
				sampler = nearest;
			} else if (name.startsWith("depthtex") || name.equals("gdepthtex")) {
				sampler = nearest;
				// na geometria a profundidade do quadro está em uso como alvo
				view = name.endsWith("2") && !geometry ? depthNoHandView
					: name.endsWith("1") || geometry ? depthOpaqueView : main.getDepthTextureView();
			} else if (name.equals("noisetex")) {
				view = noise;
				sampler = repeat;
			} else if (name.equals("gtexture") || name.equals("tex") || name.equals("stardust_texture")) {
				Bound bound = game.get("Sampler0");
				view = bound == null ? white : bound.view();
				sampler = bound == null ? nearest : bound.sampler();
			} else if (name.equals("lightmap")) {
				Bound bound = game.get("Sampler2");
				view = bound == null ? white : bound.view();
				if (bound != null) sampler = bound.sampler();
			} else {
				view = name.equals("normals") ? flatNormal : name.equals("specular") ? black : white;
			}
		}
		pass.bindTexture(name, view, sampler);
	}

	// ---- recursos ----

	private static GpuSampler sampler(AddressMode address, FilterMode filter) {
		return RenderSystem.getDevice().createSampler(address, address, filter, filter, 1, OptionalDouble.empty());
	}

	private GpuTexture texture(String label, TextureFormat format, int w, int h) {
		int usage = GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT;
		GpuTexture texture = RenderSystem.getDevice().createTexture("Stardust " + label, usage, format, w, h, 1, 1);
		owned.add(texture);
		return texture;
	}

	private GpuTextureView view(GpuTexture texture) {
		GpuTextureView view = RenderSystem.getDevice().createTextureView(texture);
		ownedViews.add(view);
		return view;
	}

	private GpuTextureView solid(int argb) {
		GpuTexture texture = texture("solid", TextureFormat.RGBA8, 1, 1);
		RenderSystem.getDevice().createCommandEncoder().clearColorTexture(texture, argb);
		return view(texture);
	}

	private GpuTextureView image(String label, NativeImage image) {
		GpuTexture texture = texture(label, TextureFormat.RGBA8, image.getWidth(), image.getHeight());
		RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, image);
		image.close();
		return view(texture);
	}

	private GpuTextureView noise(int size) {
		NativeImage image = new NativeImage(size, size, false);
		Random random = new Random(size);
		for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) image.setPixel(x, y, 0xFF000000 | random.nextInt(0x1000000));
		return image("noise", image);
	}

	/** {@code texture.<estágio>.<nome>} e {@code texture.noisetex}. */
	private void customTextures() throws IOException {
		for (var entry : sources.properties().entrySet()) {
			String[] key = entry.getKey().split("\\.");
			if (!key[0].equals("texture") || key.length < 2) continue;
			byte[] bytes = pack.bytes(entry.getValue().trim());
			if (bytes == null) {
				StardustBoost.LOGGER.warn("Shader pack: {} = {} sem suporte ou ausente", entry.getKey(), entry.getValue());
				continue;
			}
			GpuTextureView view = image(entry.getKey(), NativeImage.read(bytes));
			String name = key[key.length - 1];
			int n = colortex(name);
			List<String> stages = key.length == 2 ? List.of("gbuffers", "prepare", "deferred", "composite") : List.of(key[1]);
			for (String stage : stages) custom.put(stage + "." + (n >= 0 ? n : name), view);
		}
	}

	private void resize(int w, int h) {
		releaseTargets();
		width = w;
		height = h;
		var device = RenderSystem.getDevice();
		var encoder = device.createCommandEncoder();
		for (int n = 0; n < targets.length; n++) {
			Target t = targets[n];
			if (t == null) continue;
			// até o menor lado valer 1: as interfaces do jogo não aceitam um nível de altura zero
			int mips = t.mipmaps ? 32 - Integer.numberOfLeadingZeros(Math.min(w, h)) : 1;
			for (int side = 0; side < 2; side++) {
				t.textures[side] = backend.texture("Stardust colortex" + n, t.format, w, h, mips);
				t.full[side] = device.createTextureView(t.textures[side]);
				t.base[side] = device.createTextureView(t.textures[side], 0, 1);
				t.levels[side] = new GpuTextureView[mips];
				for (int level = 0; level < mips; level++) t.levels[side][level] = device.createTextureView(t.textures[side], level, 1);
				encoder.clearColorTexture(t.textures[side], t.clearColor);
			}
			t.current = 0;
		}
		int usage = GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT;
		depthOpaque = device.createTexture("Stardust depthtex1", usage, TextureFormat.DEPTH32, w, h, 1, 1);
		depthNoHand = device.createTexture("Stardust depthtex2", usage, TextureFormat.DEPTH32, w, h, 1, 1);
		depthOpaqueView = device.createTextureView(depthOpaque);
		depthNoHandView = device.createTextureView(depthNoHand);
	}

	private void releaseTargets() {
		backend.release();
		for (Target t : targets) {
			if (t == null || t.textures[0] == null) continue;
			for (int side = 0; side < 2; side++) {
				for (GpuTextureView view : t.levels[side]) view.close();
				t.full[side].close();
				t.base[side].close();
				t.textures[side].close();
			}
			t.textures[0] = t.textures[1] = null;
		}
		if (depthOpaque != null) {
			depthOpaqueView.close();
			depthNoHandView.close();
			depthOpaque.close();
			depthNoHand.close();
			depthOpaque = null;
		}
		width = height = 0;
	}

	@Override
	public void close() {
		releaseTargets();
		for (Variant v : variants) {
			if (v.block != null) v.block.close();
			if (v.data != null) MemoryUtil.memFree(v.data);
		}
		ownedViews.forEach(GpuTextureView::close);
		owned.forEach(GpuTexture::close);
		List.of(linear, nearest, repeat, compare).forEach(GpuSampler::close);
		if (triangle != null) triangle.close();
	}

	int attachments() {
		return attachments.size();
	}

	int writes(RenderPipeline pipeline) {
		for (Variant v : variants) if (v.pipeline == pipeline) return v.writes;
		return 1;
	}
}
