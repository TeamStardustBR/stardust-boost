package br.com.teamstardust.boost.shaders;

import br.com.teamstardust.boost.vulkan.ShaderCompiler;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.lwjgl.util.shaderc.Shaderc;

/** Do pacote ao GLSL traduzido: macros do formato, shaders.properties, pré-processamento e tradução de cada programa. */
public final class ShaderPrograms {
	/** O que as macros padrão contam sobre o jogo e a placa: versões como 260102 e 330; o resto como LINUX, NVIDIA, GEFORCE. */
	public record Environment(int mcVersion, int glVersion, int glslVersion, String os, String vendor, String renderer) {}

	/** Um entre {@code graphics}, {@code compute} e {@code error} não é nulo. */
	public record Result(String name, ShaderTranslator.Program graphics, ShaderTranslator.Compute compute, String error) {}

	/** @param disabled programas que o próprio pacote desliga */
	public record Loaded(List<Result> programs, List<String> disabled, Set<String> features) {}

	private static final List<String> RENDER_STAGES = List.of("NONE", "SKY", "SUNSET", "CUSTOM_SKY", "SUN", "MOON", "STARS", "VOID",
		"TERRAIN_SOLID", "TERRAIN_CUTOUT_MIPPED", "TERRAIN_CUTOUT", "ENTITIES", "BLOCK_ENTITIES", "DESTROY", "OUTLINE", "DEBUG", "HAND_SOLID",
		"TERRAIN_TRANSLUCENT", "TRIPWIRE", "PARTICLES", "CLOUDS", "RAIN_SNOW", "WORLD_BORDER", "HAND_TRANSLUCENT");
	private static final Pattern VERSION = Pattern.compile("(?m)^[ \\t]*#[ \\t]*version\\b.*$");
	private static final Pattern DIRECTIVE = Pattern.compile("\\s*#\\s*(if|ifdef|ifndef|elif|else|endif|define|undef)\\b.*");
	private static final Pattern PROPERTY = Pattern.compile("\\s*(program\\.[^=\\s]+\\.enabled|iris\\.features\\.(?:required|optional))\\s*[=:]\\s*(.*)");

	private ShaderPrograms() {}

	static String macros(Environment env, Set<String> features) {
		StringBuilder out = new StringBuilder();
		out.append("#define MC_VERSION ").append(env.mcVersion()).append('\n');
		out.append("#define MC_GL_VERSION ").append(env.glVersion()).append('\n');
		out.append("#define MC_GLSL_VERSION ").append(env.glslVersion()).append('\n');
		out.append("#define MC_OS_").append(env.os()).append('\n');
		out.append("#define MC_GL_VENDOR_").append(env.vendor()).append('\n');
		out.append("#define MC_GL_RENDERER_").append(env.renderer()).append('\n');
		out.append("#define MC_RENDER_QUALITY 1.0\n#define MC_SHADOW_QUALITY 1.0\n#define MC_HAND_DEPTH 0.125\n#define IS_IRIS\n");
		for (int i = 0; i < RENDER_STAGES.size(); i++) out.append("#define MC_RENDER_STAGE_").append(RENDER_STAGES.get(i)).append(' ').append(i).append('\n');
		features.forEach(f -> out.append("#define IRIS_FEATURE_").append(f).append('\n'));
		return out.toString();
	}

	/** Pré-processa com as macros no topo e devolve as linhas do fonte na posição original. */
	private static String preprocess(String name, String source, String macros, int kind) throws ShaderCompiler.Failure {
		String head = "#version 450\n" + macros;
		String body = VERSION.matcher(source).replaceFirst("");
		String out = ShaderCompiler.preprocess(name, head + body, kind);
		int start = 0;
		for (long i = head.lines().count(); i > 0; i--) start = out.indexOf('\n', start) + 1;
		return out.substring(start);
	}

	/** Linhas de shaders.properties que valem com essas macros: chave → valor. */
	private static Map<String, String> properties(String text, String macros) throws IOException, ShaderCompiler.Failure {
		List<String[]> entries = new ArrayList<>();
		StringBuilder source = new StringBuilder();
		for (String line : text.replaceAll("\\\\\n", " ").split("\n")) {
			Matcher property = PROPERTY.matcher(line);
			if (property.matches()) {
				// um nome no lugar da linha: senão o pré-processador trocaria as opções citadas no valor
				source.append("stardust_line_").append(entries.size());
				entries.add(new String[] {property.group(1), property.group(2).strip()});
			} else if (DIRECTIVE.matcher(line).matches()) {
				source.append(line.replaceFirst("#\\s*define\\s+(\\w+)", "#undef $1\n#define $1"));
			}
			source.append('\n');
		}
		Map<String, String> out = new LinkedHashMap<>();
		Matcher kept = Pattern.compile("stardust_line_(\\d+)").matcher(preprocess("shaders.properties", source.toString(), macros,
			Shaderc.shaderc_vertex_shader));
		while (kept.find()) {
			String[] e = entries.get(Integer.parseInt(kept.group(1)));
			out.merge(e[0], e[1], (a, b) -> e[0].startsWith("iris.") ? a + " " + b : b);
		}
		return out;
	}

	/** Valor de program.x.enabled: nomes de opções booleanas com !, &amp;&amp;, || e parênteses. */
	static boolean enabled(String expression, Set<String> on) {
		List<String> tokens = new ArrayList<>(Pattern.compile("\\w+|&&|\\|\\||!|\\(|\\)|\\S").matcher(expression).results().map(m -> m.group()).toList());
		boolean value = or(tokens, on);
		if (!tokens.isEmpty()) throw new IllegalStateException("expressão inválida: " + expression);
		return value;
	}

	private static boolean or(List<String> t, Set<String> on) {
		boolean value = and(t, on);
		while (!t.isEmpty() && t.getFirst().equals("||")) {
			t.removeFirst();
			value |= and(t, on);
		}
		return value;
	}

	private static boolean and(List<String> t, Set<String> on) {
		boolean value = primary(t, on);
		while (!t.isEmpty() && t.getFirst().equals("&&")) {
			t.removeFirst();
			value &= primary(t, on);
		}
		return value;
	}

	private static boolean primary(List<String> t, Set<String> on) {
		if (t.isEmpty()) throw new IllegalStateException("expressão incompleta");
		String token = t.removeFirst();
		if (token.equals("!")) return !primary(t, on);
		if (token.equals("(")) {
			boolean value = or(t, on);
			if (t.isEmpty() || !t.removeFirst().equals(")")) throw new IllegalStateException("parêntese sem par");
			return value;
		}
		return token.equals("true") || !token.equals("false") && on.contains(token);
	}

	static ShaderTranslator.Geometry geometry(String program) {
		if (program.matches("(shadow(_\\w+)?|gbuffers_(terrain\\w*|water|damagedblock))")) return ShaderTranslator.Geometry.TERRAIN;
		return program.startsWith("gbuffers_") ? ShaderTranslator.Geometry.ENTITY : ShaderTranslator.Geometry.FULLSCREEN;
	}

	/**
	 * Traduz todos os programas de uma pasta de {@link ShaderPack#folder}. Erro num programa vira {@link Result#error}.
	 *
	 * @param optional liga também os recursos de iris.features.optional
	 */
	public static Loaded load(ShaderPack pack, String folder, Environment env, boolean optional, Map<String, String> overrides,
			Executor executor) throws IOException, ShaderCompiler.Failure {
		Map<String, String> options = pack.options(overrides);
		String text = pack.text("shaders.properties");
		if (text == null) text = "";
		StringBuilder defines = new StringBuilder();
		options.forEach((name, value) -> defines.append("#define ").append(name).append(' ').append(value).append('\n'));
		// os recursos vêm do próprio arquivo: a primeira leitura os descobre, a segunda enxerga as macros deles
		Map<String, String> first = properties(text, macros(env, Set.of()) + defines);
		Set<String> features = new LinkedHashSet<>();
		for (String key : optional ? List.of("iris.features.required", "iris.features.optional") : List.of("iris.features.required")) {
			for (String feature : first.getOrDefault(key, "").split("[\\s,]+")) if (feature.matches("\\w+")) features.add(feature);
		}
		String macros = macros(env, features);
		Map<String, String> properties = properties(text, macros + defines);

		List<String> disabled = new ArrayList<>();
		List<CompletableFuture<Result>> results = new ArrayList<>();
		for (var files : pack.programs(folder)) {
			String condition = properties.get("program." + files.name() + ".enabled");
			try {
				if (condition != null && !enabled(condition, options.keySet())) {
					disabled.add(files.name());
					continue;
				}
			} catch (IllegalStateException e) {
				results.add(CompletableFuture.completedFuture(new Result(files.name(), null, null, files.name() + ": " + e.getMessage())));
				continue;
			}
			if (files.compute() != null) {
				results.add(CompletableFuture.supplyAsync(() -> compute(pack, files, macros, overrides), executor));
			}
			if (files.vertex() != null || files.fragment() != null) {
				results.add(CompletableFuture.supplyAsync(() -> graphics(pack, files, macros, overrides), executor));
			}
		}
		return new Loaded(results.stream().map(CompletableFuture::join).toList(), disabled, features);
	}

	private static Result graphics(ShaderPack pack, ShaderPack.ProgramFiles files, String macros, Map<String, String> overrides) {
		try {
			if (files.vertex() == null || files.fragment() == null) throw new IllegalStateException("falta o .vsh ou o .fsh");
			String vertex = preprocess(files.vertex(), ShaderTranslator.mark(pack.source(files.vertex(), overrides)), macros, Shaderc.shaderc_vertex_shader);
			String fragment = preprocess(files.fragment(), ShaderTranslator.mark(pack.source(files.fragment(), overrides)), macros,
				Shaderc.shaderc_fragment_shader);
			String base = files.name().substring(files.name().lastIndexOf('/') + 1);
			return new Result(files.name(), ShaderTranslator.translate(geometry(base), vertex, fragment), null, null);
		} catch (IOException | ShaderCompiler.Failure | RuntimeException e) {
			return new Result(files.name(), null, null, files.name() + ": " + e.getMessage());
		}
	}

	private static Result compute(ShaderPack pack, ShaderPack.ProgramFiles files, String macros, Map<String, String> overrides) {
		String name = files.name() + ".csh";
		try {
			String source = preprocess(name, ShaderTranslator.mark(pack.source(files.compute(), overrides)), macros, Shaderc.shaderc_compute_shader);
			return new Result(name, null, ShaderTranslator.translateCompute(source), null);
		} catch (IOException | ShaderCompiler.Failure | RuntimeException e) {
			return new Result(name, null, null, name + ": " + e.getMessage());
		}
	}
}
