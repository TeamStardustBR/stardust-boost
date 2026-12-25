package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.teamstardust.boost.vulkan.BackendChoice;
import br.com.teamstardust.boost.vulkan.ShaderCompiler;
import br.com.teamstardust.boost.vulkan.ShaderRewriter;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.preprocessor.GlslPreprocessor;
import com.mojang.blaze3d.shaders.ShaderType;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.jar.JarFile;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VulkanShaderTest {
	private static final Set<String> used = new HashSet<>();

	private static InputStream asset(String path) {
		InputStream in = RenderPipelines.class.getResourceAsStream("/assets/minecraft/" + path);
		if (in == null) throw new AssertionError("asset ausente: " + path);
		return in;
	}

	private static String read(String path) throws IOException {
		try (InputStream in = asset(path)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}

	/** Como o ShaderManager do jogo: resolve os moj_import e injeta os defines. */
	private static String source(Identifier id, ShaderType type, ShaderDefines defines) throws IOException {
		String path = "shaders/" + id.getPath() + (type == ShaderType.VERTEX ? ".vsh" : ".fsh");
		used.add(path);
		GlslPreprocessor preprocessor = new GlslPreprocessor() {
			private final Set<String> imported = new HashSet<>();

			@Override
			public String applyImport(boolean relative, String name) {
				String include = "shaders/include/" + Identifier.parse(name).getPath();
				try {
					return imported.add(include) ? read(include) : null;
				} catch (IOException e) {
					throw new AssertionError(e);
				}
			}
		};
		return GlslPreprocessor.injectDefines(String.join("", preprocessor.process(read(path))), defines);
	}

	private static void compile(List<String> failures, String name, Identifier vertex, Identifier fragment, ShaderDefines defines, List<String> attributes) {
		try (var spirv = ShaderCompiler.compile(name, source(vertex, ShaderType.VERTEX, defines), source(fragment, ShaderType.FRAGMENT, defines), attributes)) {
			assertTrue(spirv.vertex().remaining() > 0);
		} catch (Exception e) {
			failures.add(name + ": " + e.getMessage());
		}
	}

	@Test
	void compilesEveryVanillaPipeline() throws Exception {
		List<String> failures = new ArrayList<>();
		for (var p : RenderPipelines.getStaticPipelines()) {
			compile(failures, p.getLocation().toString(), p.getVertexShader(), p.getFragmentShader(), p.getShaderDefines(),
				p.getVertexFormat().getElementAttributeNames());
		}
		// os passes de pós-processamento são montados a partir de JSON em tempo de execução
		File jar = new File(RenderPipelines.class.getProtectionDomain().getCodeSource().getLocation().toURI());
		List<String> files;
		try (JarFile j = new JarFile(jar)) {
			files = j.stream().map(e -> e.getName()).filter(n -> n.startsWith("assets/minecraft/")).map(n -> n.substring("assets/minecraft/".length())).toList();
		}
		for (String file : files) {
			if (!file.startsWith("post_effect/") || !file.endsWith(".json")) continue;
			for (var pass : JsonParser.parseString(read(file)).getAsJsonObject().getAsJsonArray("passes")) {
				var o = pass.getAsJsonObject();
				compile(failures, file, Identifier.parse(o.get("vertex_shader").getAsString()), Identifier.parse(o.get("fragment_shader").getAsString()),
					ShaderDefines.EMPTY, List.of());
			}
		}
		assertEquals(List.of(), failures);
		List<String> unused = files.stream().filter(n -> (n.endsWith(".vsh") || n.endsWith(".fsh")) && !used.contains(n)).toList();
		System.out.println("shaders compilados: " + used.size() + ", sem pipeline: " + unused);
		assertEquals(List.of(), unused);
	}

	@Test
	void compilesDerivedTerrain() throws Exception {
		Identifier terrain = Identifier.withDefaultNamespace("core/terrain");
		var p = RenderPipelines.SOLID_TERRAIN;
		String vertex = TerrainShader.derive(source(terrain, ShaderType.VERTEX, p.getShaderDefines()), true);
		String fragment = TerrainShader.derive(source(terrain, ShaderType.FRAGMENT, p.getShaderDefines()), false);
		try (var spirv = ShaderCompiler.compile("terrain", vertex, fragment, p.getVertexFormat().getElementAttributeNames())) {
			assertTrue(spirv.program().sectionAttribute());
		}
	}

	@Test
	void matchesVaryingsByNameAndFillsMissingInputs() {
		var program = ShaderRewriter.rewrite(
			"#version 330\nin vec3 Position;\nin vec4 Color;\nout vec2 a;\nflat out int b;\nvoid main() { gl_Position = vec4(gl_VertexID); }",
			"#version 330\nflat in int b;\nin vec2 a;\nin float ghost;\nuniform sampler2D S;\nuniform isamplerBuffer T;\nlayout(std140) uniform U { vec4 x; };\nout vec4 c;\nvoid main() {}",
			List.of("Position"));
		assertTrue(program.vertex().contains("layout(location = 0) in vec3 Position;"));
		assertTrue(program.vertex().contains("vec4 Color = vec4(0.0, 0.0, 0.0, 1.0);"));
		assertTrue(program.vertex().contains("gl_VertexIndex") && program.vertex().contains("void stardust_main()"));
		assertTrue(program.fragment().contains("layout(location = 1) flat in int b;"));
		assertTrue(program.fragment().contains("layout(location = 0) in vec2 a;"));
		assertTrue(program.fragment().contains("float ghost = float(0);"));
		assertEquals(List.of("U", "S", "T"), program.bindings().stream().map(ShaderRewriter.Binding::name).toList());
		assertEquals(ShaderRewriter.Kind.TEXEL_BUFFER, program.bindings().get(2).kind());
	}

	@Test
	void choosesBackend(@TempDir Path dir) throws IOException {
		assertTrue(!BackendChoice.decide(null, false, false).vulkan());
		assertTrue(!BackendChoice.decide("opengl", false, false).vulkan());
		assertTrue(BackendChoice.decide("Vulkan", false, false).vulkan());
		assertTrue(!BackendChoice.decide("vulkan", true, false).vulkan());
		assertTrue(!BackendChoice.decide("vulkan", false, true).vulkan());
		Path file = dir.resolve("c.properties");
		assertEquals(null, BackendChoice.configured(file, null));
		Files.writeString(file, "backend=vulkan\n");
		assertEquals("vulkan", BackendChoice.configured(file, null));
		assertEquals("opengl", BackendChoice.configured(file, "opengl"));
	}
}
