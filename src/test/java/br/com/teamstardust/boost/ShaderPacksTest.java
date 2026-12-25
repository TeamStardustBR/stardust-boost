package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL43C.*;

import br.com.teamstardust.boost.shaders.ShaderPack;
import br.com.teamstardust.boost.shaders.ShaderPrograms;
import br.com.teamstardust.boost.shaders.ShaderTranslator;
import br.com.teamstardust.boost.vulkan.ShaderCompiler;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.lwjgl.opengl.ARBParallelShaderCompile;
import org.lwjgl.opengl.GL;

/** Todos os programas dos pacotes instalados, compilados e ligados pelo driver OpenGL e compilados para SPIR-V. */
@EnabledIfSystemProperty(named = "stardust.shaderpacks", matches = ".+")
class ShaderPacksTest {
	private record Row(String pack, String config, List<ShaderPrograms.Result> results, int disabled, long translation, Set<String> features) {}

	private record Config(String name, boolean optional, Map<String, String> overrides) {}

	private static final List<Config> CONFIGS = List.of(
		new Config("desligados", false, Map.of()),
		new Config("ligados", true, Map.of()),
		// os compute e as imagens só existem com a luz colorida ligada, que vem desligada de fábrica
		new Config("ligados + luz colorida", true,
			Map.of("MULTICOLORED_BLOCKLIGHT", "true", "COLORED_LIGHTING", "128", "COLORED_LIGHTS", "true", "VX_SUPPORT", "true")));

	@Test
	void compilesEveryProgramOfEveryPack() throws Exception {
		if (!glfwInit()) throw new AssertionError("GLFW não iniciou");
		ExecutorService pool = Executors.newFixedThreadPool(Math.min(8, Runtime.getRuntime().availableProcessors()));
		long window = 0;
		try {
			glfwDefaultWindowHints();
			glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
			glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
			glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
			glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
			glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE);
			window = glfwCreateWindow(16, 16, "shader packs", 0, 0);
			if (window == 0) throw new AssertionError("sem contexto 3.3 core");
			glfwMakeContextCurrent(window);
			GL.createCapabilities();
			run(pool);
		} finally {
			pool.shutdownNow();
			if (window != 0) glfwDestroyWindow(window);
			glfwTerminate();
		}
	}

	private static ShaderPrograms.Environment environment() {
		String vendor = glGetString(GL_VENDOR).toUpperCase(), renderer = glGetString(GL_RENDERER).toUpperCase();
		int gl = glGetInteger(GL_MAJOR_VERSION) * 100 + glGetInteger(GL_MINOR_VERSION) * 10;
		int glsl = Integer.parseInt(glGetString(GL_SHADING_LANGUAGE_VERSION).split(" ")[0].replace(".", ""));
		return new ShaderPrograms.Environment(260102, gl, glsl, "LINUX",
			vendor.contains("NVIDIA") ? "NVIDIA" : vendor.contains("INTEL") ? "INTEL" : vendor.contains("AMD") || vendor.contains("ATI") ? "AMD" : "MESA",
			renderer.contains("GEFORCE") ? "GEFORCE" : renderer.contains("RADEON") ? "RADEON" : renderer.contains("INTEL") ? "INTEL" : "OTHER");
	}

	private static void run(ExecutorService pool) throws Exception {
		var env = environment();
		System.out.println("GL " + glGetString(GL_VERSION) + " | " + env);
		List<Path> packs;
		try (var files = Files.list(Path.of(System.getProperty("stardust.shaderpacks")))) {
			packs = files.filter(p -> p.toString().endsWith(".zip") || Files.isDirectory(p)).sorted().toList();
		}
		// o driver compila em paralelo se os pedidos vierem todos antes da primeira pergunta
		if (GL.getCapabilities().GL_ARB_parallel_shader_compile) ARBParallelShaderCompile.glMaxShaderCompilerThreadsARB(8);
		Map<String, Integer> gl = new HashMap<>();
		Map<String, CompletableFuture<String>> vulkan = new HashMap<>();
		List<Row> rows = new ArrayList<>();
		for (Path path : packs) {
			try (var pack = ShaderPack.open(path)) {
				Set<String> folders = new LinkedHashSet<>();
				for (String d : new String[] {"minecraft:overworld", "minecraft:the_nether", "minecraft:the_end"}) folders.add(pack.folder(d));
				for (var config : CONFIGS) {
					long translation = 0;
					int disabled = 0;
					List<ShaderPrograms.Result> results = new ArrayList<>();
					Set<String> features = new LinkedHashSet<>();
					for (String folder : folders) {
						long start = System.nanoTime();
						var loaded = ShaderPrograms.load(pack, folder, env, config.optional, config.overrides, pool);
						translation += System.nanoTime() - start;
						disabled += loaded.disabled().size();
						results.addAll(loaded.programs());
						features.addAll(loaded.features());
					}
					rows.add(new Row(path.getFileName().toString(), config.name, results, disabled, translation / 1_000_000, features));
				}
			}
		}
		// só depois de traduzir tudo, para o tempo da tradução por pacote não incluir a espera pelos compiladores
		long check = System.nanoTime();
		for (var row : rows) {
			for (var r : row.results) {
				if (r.error() != null) continue;
				gl.computeIfAbsent(key(r), k -> submit(r));
				vulkan.computeIfAbsent(key(r), k -> CompletableFuture.supplyAsync(() -> vulkan(r), pool));
			}
		}
		Map<String, String> checked = new HashMap<>();
		List<String> table = new ArrayList<>();
		Set<String> failures = new LinkedHashSet<>();
		for (var row : rows) {
			int computes = 0, glOk = 0, vulkanOk = 0;
			for (var r : row.results) {
				if (r.compute() != null) computes++;
				String where = row.pack + " [" + row.config + "] " + r.name() + " ";
				String error = r.error() != null ? r.error() : checked.computeIfAbsent(key(r), k -> openGl(r, gl.get(k)));
				if (error.isEmpty()) glOk++;
				else failures.add(where + "GL: " + error);
				String other = r.error() != null ? r.error() : vulkan.get(key(r)).join();
				if (other.isEmpty()) vulkanOk++;
				else failures.add(where + "Vulkan: " + other);
			}
			table.add(String.format("%-36s %-24s programas %3d (compute %2d, desligados pelo pacote %3d)  GL %3d  Vulkan %3d  tradução %4d ms  %s",
				row.pack, row.config, row.results.size(), computes, row.disabled, glOk, vulkanOk, row.translation, row.features));
		}
		System.out.println("fontes distintas: " + gl.size() + ", compilação GL e Vulkan: " + (System.nanoTime() - check) / 1_000_000 + " ms");
		table.forEach(System.out::println);
		// uma amostra de cada erro: sem o nome do programa e os números de linha
		Map<String, String> samples = new LinkedHashMap<>();
		failures.forEach(f -> samples.putIfAbsent(f.substring(0, f.indexOf(' ')) + f.substring(f.indexOf("] ") + 2).replaceAll("world-?\\d/|\\w+\\.[vfc]sh:|\\d+|^\\S+ ", ""), f));
		samples.values().stream().limit(60).forEach(f -> System.out.println(f.substring(0, Math.min(f.length(), 500))));
		assertEquals(0, failures.size(), "falhas");
	}

	private static String key(ShaderPrograms.Result r) {
		return r.compute() != null ? r.compute().source() : r.graphics().vertex() + r.graphics().fragment() + r.graphics().attributes();
	}

	private static String vulkan(ShaderPrograms.Result r) {
		try (var spirv = r.compute() != null ? ShaderCompiler.compute(r.name(), r.compute().source())
				: ShaderCompiler.compile(r.name(), r.graphics().vertex(), r.graphics().fragment(), r.graphics().attributes())) {
			return "";
		} catch (ShaderCompiler.Failure | RuntimeException e) {
			return String.valueOf(e.getMessage());
		}
	}

	/** Pede a compilação e a ligação sem perguntar nada, para não esperar o driver. */
	private static int submit(ShaderPrograms.Result r) {
		int program = glCreateProgram();
		Map<Integer, String> stages = new LinkedHashMap<>();
		if (r.compute() != null) stages.put(GL_COMPUTE_SHADER, r.compute().source());
		else {
			stages.put(GL_VERTEX_SHADER, r.graphics().vertex());
			stages.put(GL_FRAGMENT_SHADER, r.graphics().fragment());
		}
		stages.forEach((kind, source) -> {
			int shader = glCreateShader(kind);
			glShaderSource(shader, source);
			glCompileShader(shader);
			glAttachShader(program, shader);
		});
		glLinkProgram(program);
		return program;
	}

	/** Devolve o log do driver, vazio se compilou e ligou. Confere também os offsets do bloco de uniforms. */
	private static String openGl(ShaderPrograms.Result r, int program) {
		int[] count = new int[1], shaders = new int[2];
		glGetAttachedShaders(program, count, shaders);
		try {
			for (int i = 0; i < count[0]; i++) {
				if (glGetShaderi(shaders[i], GL_COMPILE_STATUS) == 0) return glGetShaderInfoLog(shaders[i]);
			}
			if (glGetProgrami(program, GL_LINK_STATUS) == 0) return "link: " + glGetProgramInfoLog(program);
			return offsets(program, r.compute() != null ? r.compute().uniforms() : r.graphics().uniforms());
		} finally {
			for (int i = 0; i < count[0]; i++) glDeleteShader(shaders[i]);
			glDeleteProgram(program);
		}
	}

	private static String offsets(int program, List<ShaderTranslator.Field> fields) {
		for (var field : fields) {
			int index = glGetUniformIndices(program, field.name() + (field.count() > 0 ? "[0]" : ""));
			if (index == GL_INVALID_INDEX) continue;
			int offset = glGetActiveUniformsi(program, index, GL_UNIFORM_OFFSET);
			if (offset != field.offset()) return "offset de " + field.name() + ": driver " + offset + ", tradutor " + field.offset();
		}
		return "";
	}
}
