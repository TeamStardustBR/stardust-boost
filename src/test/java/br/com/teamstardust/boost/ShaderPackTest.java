package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import br.com.teamstardust.boost.shaders.ShaderPack;
import br.com.teamstardust.boost.shaders.ShaderPrograms;
import br.com.teamstardust.boost.shaders.ShaderTranslator;
import br.com.teamstardust.boost.shaders.ShaderTranslator.Field;
import br.com.teamstardust.boost.shaders.ShaderTranslator.Geometry;
import br.com.teamstardust.boost.vulkan.ShaderCompiler;
import br.com.teamstardust.boost.vulkan.ShaderRewriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShaderPackTest {
	private static final ShaderPrograms.Environment ENV = new ShaderPrograms.Environment(260102, 330, 330, "LINUX", "NVIDIA", "GEFORCE");

	private static void write(Path root, String name, String text) throws IOException {
		Path file = root.resolve(name);
		Files.createDirectories(file.getParent());
		Files.writeString(file, text);
	}

	private static void compiles(ShaderTranslator.Program program) throws ShaderCompiler.Failure {
		ShaderCompiler.compile("teste", program.vertex(), program.fragment(), program.attributes()).close();
	}

	@Test
	void expandsIncludesAndAppliesOptions(@TempDir Path dir) throws IOException {
		write(dir, "shaders/lib/a.glsl", "#include \"b.glsl\"\n//#define FOG // nevoa\n#define QUALITY 2 // [1 2 3]\nconst int res = 1024; // [1024 2048]\n");
		write(dir, "shaders/lib/b.glsl", "float b;\n#include \"/lib/b.glsl\"\n#include \"../../fora.glsl\"\n");
		write(dir, "shaders/final.fsh", "#version 120\n#include \"/lib/a.glsl\"\n/*\n#include \"/nada\"\n*/\n");
		write(dir, "fora.glsl", "float fora;");
		try (var pack = ShaderPack.open(dir)) {
			assertThrows(IOException.class, () -> pack.source("final.fsh", Map.of()));
			write(dir, "shaders/lib/b.glsl", "float b;\n#include \"/lib/b.glsl\"\n");
			String source = pack.source("final.fsh", Map.of("FOG", "true", "QUALITY", "3", "res", "2048"));
			assertTrue(source.contains("float b;") && source.contains("#error include em ciclo"));
			assertTrue(source.contains("\n#define FOG // nevoa") && source.contains("#define QUALITY 3 // [1 2 3]"));
			assertTrue(source.contains("const int res = 2048; // [1024 2048]") && source.contains("#include \"/nada\""));
			assertEquals(Map.of("QUALITY", "2"), pack.options(Map.of()));
			assertEquals(Map.of("QUALITY", "2", "FOG", ""), pack.options(Map.of("FOG", "true")));
		}
	}

	@Test
	void loadsDimensionFoldersAndProperties(@TempDir Path dir) throws Exception {
		String vertex = "#version 120\nvoid main() { gl_Position = ftransform(); }";
		String fragment = "#version 120\nvoid main() { gl_FragColor = vec4(1.0); }";
		for (String name : new String[] {"final", "composite", "deferred"}) {
			write(dir, "shaders/world0/" + name + ".vsh", vertex);
			write(dir, "shaders/world0/" + name + ".fsh", fragment);
		}
		write(dir, "shaders/world0/composite1.vsh", vertex);
		write(dir, "shaders/world0/composite1.fsh", "#version 120\nvoid main() {}\n#error quebrado");
		write(dir, "shaders/lib/s.glsl", "#define BLOOM\n//#define AO\n");
		write(dir, "shaders/shaders.properties", "#---- comentario\nprogram.world0/composite.enabled=BLOOM && !AO\n#if MC_VERSION >= 260000\n"
			+ "program.world0/deferred.enabled = AO\n#endif\niris.features.optional = CUSTOM_IMAGES \\\n SSBO\n");
		try (var pack = ShaderPack.open(dir)) {
			assertEquals("world0/", pack.folder("minecraft:overworld"));
			assertEquals("", pack.folder("minecraft:the_nether"));
			var loaded = ShaderPrograms.load(pack, "world0/", ENV, true, Map.of(), Runnable::run);
			assertEquals(List.of("world0/deferred"), loaded.disabled());
			assertEquals(java.util.Set.of("CUSTOM_IMAGES", "SSBO"), loaded.features());
			assertEquals(3, loaded.programs().size());
			var broken = loaded.programs().stream().filter(p -> p.error() != null).toList();
			assertEquals(1, broken.size());
			assertTrue(broken.getFirst().error().startsWith("world0/composite1: ") && broken.getFirst().error().contains("quebrado"), broken.getFirst().error());
		}
	}

	@Test
	void translatesOldGlsl() throws Exception {
		var program = ShaderTranslator.translate(Geometry.TERRAIN, """
			#version 120
			attribute vec4 mc_Entity;
			varying vec2 uv;
			varying vec3 wide;
			uniform float time;
			void main() { uv = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy; wide = gl_Normal * time + mc_Entity.xyz; gl_Position = ftransform(); }
			""", """
			#version 120
			varying vec2 uv;
			varying vec4 wide;
			varying float missing;
			uniform sampler2D texture;
			uniform sampler2DShadow shadowtex0;
			uniform float time;
			void main() {
				/* DRAWBUFFERS:06 */
				gl_FragData[0] = texture2D(texture, uv) * missing * time;
				gl_FragData[1] = wide + shadow2D(shadowtex0, vec3(uv, 0.5));
			}
			""");
		assertEquals(List.of(0, 6), program.drawBuffers());
		assertEquals(List.of("stardust_Position", "stardust_Normal", "stardust_UV0", "mc_Entity"), program.attributes());
		assertTrue(program.fragment().contains("uniform sampler2D gtexture;") && program.fragment().contains("texture(gtexture, uv)"));
		assertTrue(program.fragment().contains("layout(location = 0) out vec4 stardust_FragData[2];"));
		assertTrue(program.fragment().contains("float missing = float(0);"));
		assertTrue(program.fragment().contains("vec4 wide = vec4(stardust_v_wide, 0);"));
		assertTrue(!program.vertex().contains("gl_Vertex") && !program.vertex().contains("varying"));
		compiles(program);
	}

	@Test
	void packsUniformsAsStd140() throws Exception {
		var program = ShaderTranslator.translate(Geometry.FULLSCREEN,
			"#version 130\nuniform vec3 a;\nuniform float b;\nvoid main() { gl_Position = ftransform() + vec4(a, b); }",
			"""
			#version 130
			const int N = 3;
			uniform mat3 m;
			uniform float list[N];
			uniform bool flag = true;
			uniform vec3 a;
			/* RENDERTARGETS: 1,12 */
			void main() { gl_FragData[1] = vec4(m * a, list[2] + float(flag)); }
			""");
		assertEquals(List.of(new Field("vec3", "a", 0, 0), new Field("float", "b", 0, 12), new Field("mat3", "m", 0, 16),
			new Field("float", "list", 3, 64), new Field("bool", "flag", 0, 112)), program.uniforms());
		assertEquals(128, program.uniformsSize());
		assertEquals(List.of(1, 12), program.drawBuffers());
		compiles(program);
	}

	@Test
	void keepsTargetsOfTheLiveBranch(@TempDir Path dir) throws Exception {
		write(dir, "shaders/final.vsh", "#version 120\nvoid main() { gl_Position = ftransform(); }");
		write(dir, "shaders/final.fsh", "#version 120\n#define SKY\nvoid main() {\n#ifdef SKY\n/* DRAWBUFFERS:3 */\n#else\n/* DRAWBUFFERS:5 */\n#endif\ngl_FragData[0] = vec4(1.0);\n}");
		try (var pack = ShaderPack.open(dir)) {
			var result = ShaderPrograms.load(pack, "", ENV, false, Map.of(), Runnable::run).programs().getFirst();
			assertEquals(null, result.error());
			assertEquals(List.of(3), result.graphics().drawBuffers());
		}
	}

	@Test
	void translatesComputeForBothApis() throws Exception {
		var compute = ShaderTranslator.translateCompute("""
			#version 430
			layout(local_size_x = 8) in;
			layout(rgba16f) uniform writeonly image3D volume;
			layout(std430, binding = 3) buffer Data { float value[]; };
			uniform int frame;
			void main() { imageStore(volume, ivec3(gl_GlobalInvocationID), vec4(value[0] + float(frame))); }
			""");
		try (var spirv = ShaderCompiler.compute("teste", compute.source())) {
			assertEquals(List.of(ShaderRewriter.Kind.UNIFORM_BUFFER, ShaderRewriter.Kind.STORAGE_BUFFER, ShaderRewriter.Kind.STORAGE_IMAGE),
				spirv.program().bindings().stream().map(ShaderRewriter.Binding::kind).toList());
			assertTrue(spirv.program().vertex().contains("layout(rgba16f, set = 0, binding = "), spirv.program().vertex());
		}
	}
}
