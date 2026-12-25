package br.com.teamstardust.boost.shaders;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * GLSL dos pacotes (120 a 430, compat) para 330 core. Lógica pura; a entrada vem pré-processada (sem macros nem comentários,
 * fora os de DRAWBUFFERS/RENDERTARGETS já marcados por {@link #mark}).
 */
public final class ShaderTranslator {
	/** Decide de onde vêm os gl_Vertex, gl_Color e as matrizes. */
	public enum Geometry { TERRAIN, ENTITY, FULLSCREEN }

	/** Campo do bloco std140; {@code count} é zero quando não é array. */
	public record Field(String type, String name, int count, int offset) {}

	/**
	 * @param drawBuffers a saída n vai para o colortex {@code drawBuffers.get(n)}
	 * @param defaults valor inicial dos uniforms que o fonte declara com um
	 */
	public record Program(String vertex, String fragment, List<Integer> drawBuffers, List<Field> uniforms, int uniformsSize,
			List<String> attributes, Map<String, String> defaults) {}

	/**
	 * Como o programa se encaixa num desenho do jogo.
	 *
	 * @param blocks blocos de uniforms do jogo, declarados nos dois estágios
	 * @param inputs declarações de entrada só do vértice (atributos do formato)
	 * @param defines nomes {@code stardust_*} que vêm dos blocos ou atributos do jogo, e não do nosso bloco
	 * @param reserved nomes usados pelas declarações acima, que o pacote não pode ocupar
	 * @param locations posição do anexo de cada colortex, ou {@code -1} se não há; nulo mantém as saídas
	 * @param alphaRef descarta a saída 0 com alfa abaixo disso; negativo não testa
	 */
	public record Game(String blocks, String inputs, Map<String, String> defines, Set<String> reserved, int[] locations, float alphaRef) {}

	public record Compute(String source, List<Field> uniforms, int uniformsSize) {}

	private static final String BLOCK = "stardust_Uniforms";
	private static final Pattern WORD = Pattern.compile("[A-Za-z_]\\w*");
	private static final String NUMERIC = "float|int|uint|bool|[biu]?vec[234]|mat[234](x[234])?";
	private static final Pattern COMMENT = Pattern.compile("(?s)//[^\n]*|/\\*.*?\\*/");
	private static final Pattern TARGETS = Pattern.compile("/\\*\\s*(DRAWBUFFERS|RENDERTARGETS)\\s*:\\s*([0-9][0-9 ,]*?)\\s*\\*/");
	private static final Pattern MARKER = Pattern.compile("\\bstardust_(DRAWBUFFERS|RENDERTARGETS)_(\\w+)");
	private static final String QUALIFIER = "(?:(?:flat|smooth|noperspective|centroid|invariant|precise|coherent|volatile|restrict|readonly|writeonly|const|lowp|mediump|highp)\\s+)";
	private static final Pattern DECLARATION = Pattern.compile("(?s)(?:layout\\s*\\(([^)]*)\\)\\s*)?(" + QUALIFIER
		+ "*)(uniform|in|out|attribute|varying)\\s+(" + QUALIFIER + "*)(\\w+)(\\s*\\[[^\\]]*\\])?\\s+([^{]*|[^{=]*=.*);");
	private static final Pattern GLOBAL = Pattern.compile("(?s)(?:layout\\s*\\([^)]*\\)\\s*)?" + QUALIFIER
		+ "*(?!struct\\b|precision\\b|uniform\\b|layout\\b)\\w+(?:\\s*\\[[^\\]]*\\])?\\s+([A-Za-z_]\\w*.*)");
	private static final Pattern NAMED = Pattern.compile(
		"\\b(?:float|int|uint|bool|[biu]?vec[234]|mat[234](?:x[234])?|[iu]?sampler\\w+)\\s+(sampler|sample|patch|buffer|shared|precise|coherent|restrict|readonly|writeonly|subroutine|smooth|flat|noperspective|uint|input|output|filter|common|partition|active)\\b");
	private static final Map<String, String> EXTENSIONS = Map.ofEntries(
		Map.entry("GL_ARB_texture_gather", "textureGather\\w*"),
		Map.entry("GL_ARB_texture_query_lod", "textureQueryLod"),
		Map.entry("GL_ARB_texture_query_levels", "textureQueryLevels"),
		Map.entry("GL_ARB_shading_language_packing", "(un)?pack([SU]norm(2x16|4x8)|Half2x16)"),
		Map.entry("GL_ARB_shader_image_load_store", "[iu]?image\\w+|memoryBarrier\\w*"),
		Map.entry("GL_ARB_shader_image_size", "imageSize"),
		Map.entry("GL_ARB_shader_storage_buffer_object", "buffer"),
		Map.entry("GL_ARB_shading_language_420pack", "binding"),
		Map.entry("GL_ARB_derivative_control", "(dFdx|dFdy|fwidth)(Fine|Coarse)"));
	private static final Map<String, String> RENAMED = Map.ofEntries(
		Map.entry("texture1D", "texture"), Map.entry("texture2D", "texture"), Map.entry("texture3D", "texture"),
		Map.entry("textureCube", "texture"), Map.entry("texture2DArray", "texture"), Map.entry("texture2DProj", "textureProj"),
		Map.entry("texture3DProj", "textureProj"), Map.entry("texture1DLod", "textureLod"), Map.entry("texture2DLod", "textureLod"),
		Map.entry("texture3DLod", "textureLod"), Map.entry("textureCubeLod", "textureLod"), Map.entry("texture2DGradARB", "textureGrad"),
		Map.entry("texture2DGrad", "textureGrad"), Map.entry("textureCubeGradARB", "textureGrad"), Map.entry("texelFetch2D", "texelFetch"),
		Map.entry("texelFetch3D", "texelFetch"), Map.entry("shadow2D", "stardust_shadow2D"), Map.entry("shadow2DLod", "stardust_shadow2DLod"),
		Map.entry("shadow2DProj", "stardust_shadow2DProj"));

	private ShaderTranslator() {}

	/** Troca os comentários de alvo por um nome que sobrevive ao pré-processador (e some com os #if mortos). */
	public static String mark(String source) {
		return COMMENT.matcher(source).replaceAll(m -> {
			Matcher targets = TARGETS.matcher(m.group());
			String text = targets.matches() ? " stardust_" + targets.group(1) + "_" + targets.group(2).replaceAll("[ ,]+", "_") + " "
				: m.group();
			return Matcher.quoteReplacement(text);
		});
	}

	/** Um estágio: instruções de nível global, na ordem do fonte. */
	private static final class Stage {
		final List<String> segments = new ArrayList<>();
		final Set<String> extensions = new LinkedHashSet<>();
		/** índice da instrução → declarações de in/out/uniform opaco que a substituem */
		final Map<Integer, List<Variable>> variables = new LinkedHashMap<>();
		final Set<String> uniforms = new LinkedHashSet<>();
		List<Integer> targets;
		private Set<String> words;

		Stage(String source) {
			source = mark(source);
			Matcher marker = MARKER.matcher(source);
			while (marker.find()) {
				targets = marker.group(1).equals("DRAWBUFFERS")
					? marker.group(2).replace("_", "").chars().map(c -> c - '0').boxed().toList()
					: Pattern.compile("_").splitAsStream(marker.group(2)).map(Integer::parseInt).toList();
			}
			source = marker.reset().replaceAll("");
			StringBuilder code = new StringBuilder();
			for (String line : source.split("\n", -1)) {
				String trimmed = line.strip();
				if (!trimmed.startsWith("#")) code.append(line);
				else if (trimmed.startsWith("#extension")) extensions.add(trimmed);
				code.append('\n');
			}
			split(code.toString());
		}

		private void split(String code) {
			int braces = 0, parens = 0, start = 0;
			for (int i = 0; i < code.length(); i++) {
				char c = code.charAt(i);
				if (c == '(') parens++;
				else if (c == ')') parens--;
				else if (c == '{') braces++;
				boolean end = c == ';' && braces == 0 && parens == 0;
				if (c == '}' && --braces == 0) {
					String segment = code.substring(start, i);
					end = segment.substring(0, segment.indexOf('{')).strip().endsWith(")"); // fim de função
				}
				if (end) {
					segments.add(code.substring(start, i + 1));
					start = i + 1;
				}
			}
			segments.add(code.substring(start));
			segments.replaceAll(s -> s.strip().equals(";") ? s.replace(";", "") : s);
		}

		void replace(String regex, Function<java.util.regex.MatchResult, String> with) {
			words = null;
			Pattern pattern = Pattern.compile(regex);
			segments.replaceAll(s -> pattern.matcher(s).replaceAll(m -> Matcher.quoteReplacement(with.apply(m))));
			variables.values().forEach(list -> list.forEach(v -> v.name = pattern.matcher(v.name).replaceAll(m -> Matcher.quoteReplacement(with.apply(m)))));
		}

		void rename(String name, String to) {
			replace("(?<![.\\w])" + name + "\\b", m -> to);
		}

		boolean uses(String word) {
			if (words == null) {
				words = new HashSet<>();
				// as declarações trocadas saíram das instruções, mas os tipos e layouts delas ainda contam
				List<String> texts = new ArrayList<>(segments);
				variables.values().forEach(list -> list.forEach(v -> texts.add(v.layout + " " + v.qualifiers + v.type + " " + v.name)));
				for (String text : texts) {
					Matcher m = WORD.matcher(text);
					while (m.find()) words.add(m.group());
				}
			}
			if (word.matches("\\w+")) return words.contains(word);
			Pattern pattern = Pattern.compile(word);
			return words.stream().anyMatch(w -> pattern.matcher(w).matches());
		}

		void add(int index, String segment) {
			segments.add(index, segment);
			words = null;
		}

		boolean declares(String types, String name) {
			Pattern pattern = Pattern.compile("(?:" + types + ")\\s+" + name + "\\b");
			return segments.stream().anyMatch(s -> s.contains(name) && pattern.matcher(s).find());
		}

		/** Nomes globais que não são uniforms: variáveis, funções, entradas e saídas. */
		Set<String> globals() {
			Set<String> names = new LinkedHashSet<>();
			variables.values().forEach(list -> list.stream().filter(v -> !"uniform".equals(v.kind)).forEach(v -> names.add(v.name)));
			for (String segment : segments) {
				Matcher m = GLOBAL.matcher(segment.strip());
				if (!m.matches()) continue;
				String rest = m.group(1);
				Matcher function = Pattern.compile("(\\w+)\\s*\\(.*", Pattern.DOTALL).matcher(rest);
				if (function.matches()) names.add(function.group(1));
				else for (String[] d : declarators(rest.replaceAll(";\\s*$", ""))) names.add(d[0]);
			}
			return names;
		}

		String body() {
			StringBuilder out = new StringBuilder();
			for (int i = 0; i < segments.size(); i++) {
				List<Variable> list = variables.get(i);
				if (list == null) {
					out.append(segments.get(i));
					continue;
				}
				out.append(segments.get(i)); // só as quebras de linha que sobraram
				list.stream().filter(v -> v.text != null).forEach(v -> out.append(v.text).append(' '));
			}
			return out.toString();
		}
	}

	private static final class Variable {
		String kind, layout, qualifiers, type, name, array, text;
	}

	/** "a = f(x, y), b[2]" → {a, "", "f(x, y)"}, {b, "[2]", null} */
	private static List<String[]> declarators(String list) {
		List<String[]> out = new ArrayList<>();
		int depth = 0, start = 0;
		for (int i = 0; i <= list.length(); i++) {
			char c = i < list.length() ? list.charAt(i) : ',';
			if (c == '(' || c == '{' || c == '[') depth++;
			else if (c == ')' || c == '}' || c == ']') depth--;
			if (c != ',' || depth != 0) continue;
			Matcher m = Pattern.compile("(?s)\\s*(\\w+)\\s*(\\[[^\\]]*\\])?\\s*(?:=(.*))?").matcher(list.substring(start, i));
			if (m.matches()) out.add(new String[] {m.group(1), m.group(2) == null ? "" : m.group(2), m.group(3)});
			start = i + 1;
		}
		return out;
	}

	private static boolean opaque(String type) {
		return type.matches("[iu]?(sampler|image)\\w+|atomic_uint");
	}

	private static void declarations(Stage stage, Map<String, String[]> uniforms, Map<String, String> defaults) {
		Map<String, String> constants = new LinkedHashMap<>();
		Pattern constant = Pattern.compile("\\bconst\\s+u?int\\s+(\\w+)\\s*=\\s*(\\d+)");
		stage.segments.forEach(s -> {
			Matcher m = constant.matcher(s);
			while (m.find()) constants.put(m.group(1), m.group(2));
		});
		for (int i = 0; i < stage.segments.size(); i++) {
			String segment = stage.segments.get(i);
			Matcher m = DECLARATION.matcher(segment.strip());
			if (!m.matches()) continue;
			String kind = switch (m.group(3)) {
				case "attribute" -> "in";
				case "varying" -> null;
				default -> m.group(3);
			};
			List<Variable> list = new ArrayList<>();
			for (String[] d : declarators(m.group(7))) {
				Variable v = new Variable();
				v.kind = kind;
				v.layout = m.group(1);
				v.qualifiers = (m.group(2) + m.group(4)).replaceAll("\\s+", " ");
				v.type = m.group(5);
				v.name = d[0];
				v.array = m.group(6) != null ? m.group(6).strip() : d[1];
				String length = v.array.replaceAll("[\\[\\]\\s]", "");
				if (constants.containsKey(length)) v.array = "[" + constants.get(length) + "]";
				if ("uniform".equals(kind) && !opaque(v.type)) {
					String size = v.array.replaceAll("[\\[\\]\\s]", "");
					if (!v.array.isEmpty() && !size.matches("\\d+")) throw new IllegalStateException("tamanho do array " + v.name + " não é um número: " + v.array);
					// o valor inicial (uniform com padrão) não existe em bloco; quem preenche o bloco dá o padrão
					if (d[2] != null) defaults.put(v.name, d[2].strip());
					String[] type = {v.type, size.isEmpty() ? "0" : size};
					String[] old = uniforms.putIfAbsent(v.name, type);
					if (old != null && (!old[0].equals(type[0]) || !old[1].equals(type[1]))) {
						throw new IllegalStateException("uniform " + v.name + " declarado como " + old[0] + " e " + type[0]);
					}
					stage.uniforms.add(v.name);
				} else {
					list.add(v);
				}
			}
			stage.segments.set(i, segment.replaceAll("[^\n]", ""));
			stage.variables.put(i, list);
			stage.words = null;
		}
	}

	private static void rename(Stage stage) {
		Set<String> words = new LinkedHashSet<>();
		for (String s : stage.segments) {
			Matcher m = NAMED.matcher(s);
			while (m.find()) words.add(m.group(1));
		}
		words.forEach(w -> stage.rename(w, "stardust_" + w));
		// "texture" virou função; o sampler de mesmo nome passa a se chamar gtexture, o nome documentado
		String sampler = stage.uses("gtexture") ? "stardust_texture" : "gtexture";
		stage.replace("\\btexture\\b(?!\\s*\\()", m -> sampler);
		stage.replace("\\b(" + String.join("|", RENAMED.keySet()) + ")\\b", m -> RENAMED.get(m.group(1)));
	}

	private static void builtins(Stage stage, Geometry geometry, boolean vertex) {
		boolean screen = geometry == Geometry.FULLSCREEN;
		String position = geometry == Geometry.TERRAIN ? "vec4(stardust_Position + stardust_ChunkOffset, 1.0)" : "vec4(stardust_Position, 1.0)";
		String modelView = screen ? "mat4(1.0)" : "stardust_ModelViewMat";
		// a tela cheia vai de 0 a 1, como no formato original
		String projection = screen ? "mat4(vec4(2.0, 0.0, 0.0, 0.0), vec4(0.0, 2.0, 0.0, 0.0), vec4(0.0, 0.0, -1.0, 0.0), vec4(-1.0, -1.0, 0.0, 1.0))"
			: "stardust_ProjMat";
		Map<String, String> map = new LinkedHashMap<>();
		map.put("gl_ModelViewMatrix", modelView);
		map.put("gl_ProjectionMatrix", projection);
		map.put("gl_ModelViewProjectionMatrix", "(" + projection + " * " + modelView + ")");
		map.put("gl_ModelViewMatrixInverse", "inverse(" + modelView + ")");
		map.put("gl_ProjectionMatrixInverse", "inverse(" + projection + ")");
		map.put("gl_ModelViewProjectionMatrixInverse", "inverse(" + projection + " * " + modelView + ")");
		map.put("gl_NormalMatrix", screen ? "mat3(1.0)" : "stardust_NormalMat");
		map.put("gl_TextureMatrix", "stardust_TextureMatrix");
		map.put("gl_Fog", "stardust_Fog(stardust_FogColor, stardust_FogDensity, stardust_FogStart, stardust_FogEnd, 1.0 / (stardust_FogEnd - stardust_FogStart))");
		map.put("gl_FogFragCoord", "stardust_FogFragCoord");
		map.put("gl_FrontColor", "stardust_FrontColor");
		if (vertex) {
			map.put("gl_Vertex", position);
			map.put("gl_Color", screen ? "vec4(1.0)" : "stardust_Color");
			map.put("gl_Normal", screen ? "vec3(0.0, 0.0, 1.0)" : "stardust_Normal");
			map.put("gl_MultiTexCoord0", "vec4(stardust_UV0, 0.0, 1.0)");
			map.put("gl_MultiTexCoord1", "vec4(stardust_UV2, 0.0, 1.0)");
			map.put("gl_MultiTexCoord2", "vec4(stardust_UV2, 0.0, 1.0)");
			map.put("gl_MultiTexCoord3", "vec4(0.0, 0.0, 0.0, 1.0)");
			map.put("ftransform", "stardust_ftransform");
		} else {
			map.put("gl_FragData", "stardust_FragData");
			map.put("gl_FragColor", "stardust_FragData[0]");
			map.put("gl_Color", "stardust_FrontColor");
		}
		stage.replace("\\b(gl_\\w+|ftransform)\\b", m -> map.getOrDefault(m.group(1), m.group(1)));
		if (vertex) {
			// nomes do perfil core que alguns programas (linhas) usam sem declarar: o formato os fornece
			Map<String, String> core = Map.of("vaPosition", "stardust_Position", "vaNormal", "stardust_Normal", "vaColor", "stardust_Color",
				"modelViewMatrix", modelView, "projectionMatrix", projection);
			core.forEach((name, value) -> {
				if (stage.uses(name) && !stage.declares("vec3|vec4|mat4", name)) stage.replace("(?<![.\\w])" + name + "\\b", m -> value);
			});
		}
		if (stage.uses("stardust_FogFragCoord")) {
			stage.add(0, "varying float stardust_FogFragCoord;");
		}
		if (stage.uses("stardust_FrontColor")) stage.add(0, "varying vec4 stardust_FrontColor;");
	}

	/** Declarações que o corpo passa a precisar por causa das trocas. */
	private static String helpers(Stage stage, Geometry geometry, boolean vertex, Map<String, String[]> uniforms, List<String> attributes,
			Set<String> provided) {
		StringBuilder out = new StringBuilder();
		if (stage.uses("stardust_Fog")) out.append("struct stardust_Fog { vec4 color; float density; float start; float end; float scale; };\n");
		if (stage.uses("stardust_TextureMatrix")) {
			// [1] e [2] levam a luz do bloco (0..240) para as coordenadas do lightmap
			out.append("const mat4 stardust_lightmap = mat4(vec4(0.00390625, 0.0, 0.0, 0.0), vec4(0.0, 0.00390625, 0.0, 0.0), "
				+ "vec4(0.0, 0.0, 1.0, 0.0), vec4(0.03125, 0.03125, 0.0, 1.0));\n"
				+ "const mat4 stardust_TextureMatrix[3] = mat4[3](mat4(1.0), stardust_lightmap, stardust_lightmap);\n");
		}
		boolean ftransform = vertex && stage.uses("stardust_ftransform");
		if (vertex) {
			String[][] inputs = {{"vec3", "stardust_Position"}, {"vec4", "stardust_Color"}, {"vec3", "stardust_Normal"}, {"vec2", "stardust_UV0"}, {"vec2", "stardust_UV2"}};
			for (String[] input : inputs) {
				if (provided.contains(input[1]) || !stage.uses(input[1]) && !(ftransform && input[1].equals("stardust_Position"))) continue;
				out.append("in ").append(input[0]).append(' ').append(input[1]).append(";\n");
				attributes.add(input[1]);
			}
		}
		String[][] builtins = {{"mat4", "stardust_ModelViewMat"}, {"mat4", "stardust_ProjMat"}, {"mat3", "stardust_NormalMat"},
			{"vec3", "stardust_ChunkOffset"}, {"vec4", "stardust_FogColor"}, {"float", "stardust_FogDensity"}, {"float", "stardust_FogStart"},
			{"float", "stardust_FogEnd"}, {"float", "mc_chunkFade"}};
		for (String[] builtin : builtins) {
			boolean implicit = ftransform && (geometry != Geometry.FULLSCREEN && (builtin[1].endsWith("ModelViewMat") || builtin[1].endsWith("ProjMat"))
				|| geometry == Geometry.TERRAIN && builtin[1].endsWith("ChunkOffset"));
			// mc_chunkFade (FADE_VARIABLE) é fornecido sem declaração
			if (provided.contains(builtin[1])) continue;
			if (implicit || stage.uses(builtin[1]) && !stage.declares("(?:in|uniform|attribute)\\s+float", builtin[1])) uniforms.putIfAbsent(builtin[1], new String[] {builtin[0], "0"});
		}
		return out.toString();
	}

	private static String ftransform(Geometry geometry) {
		return switch (geometry) {
			case TERRAIN -> "stardust_ProjMat * stardust_ModelViewMat * vec4(stardust_Position + stardust_ChunkOffset, 1.0)";
			case ENTITY -> "stardust_ProjMat * stardust_ModelViewMat * vec4(stardust_Position, 1.0)";
			case FULLSCREEN -> "vec4(stardust_Position.xy * 2.0 - 1.0, -stardust_Position.z, 1.0)";
		};
	}

	private static int round(int value, int to) {
		return (value + to - 1) / to * to;
	}

	private static List<Field> layout(Map<String, String[]> uniforms, int[] size) {
		List<Field> fields = new ArrayList<>();
		uniforms.forEach((name, u) -> {
			String type = u[0];
			int count = Integer.parseInt(u[1]);
			int align, bytes;
			if (type.matches("float|int|uint|bool")) align = bytes = 4;
			else if (type.matches("[biu]?vec2")) align = bytes = 8;
			else if (type.matches("[biu]?vec[34]")) {
				align = 16;
				bytes = (type.charAt(type.length() - 1) - '0') * 4;
			} else if (type.matches("mat[234](x[234])?")) {
				align = 16;
				bytes = 16 * (type.charAt(3) - '0');
			} else {
				throw new IllegalStateException("tipo de uniform sem suporte: " + type + " " + name);
			}
			if (count > 0) {
				align = 16;
				bytes = round(bytes, 16) * count;
			}
			size[0] = round(size[0], align);
			fields.add(new Field(type, name, count, size[0]));
			size[0] += bytes;
		});
		size[0] = round(size[0], 16);
		return fields;
	}

	private static String block(List<Field> fields) {
		if (fields.isEmpty()) return "";
		StringBuilder out = new StringBuilder("layout(std140) uniform " + BLOCK + " {\n");
		for (Field f : fields) out.append('\t').append(f.type).append(' ').append(f.name).append(f.count > 0 ? "[" + f.count + "]" : "").append(";\n");
		return out.append("};\n").toString();
	}

	private static String header(String version, Stage stage) {
		StringBuilder out = new StringBuilder("#version ").append(version).append('\n');
		stage.extensions.forEach(e -> out.append(e).append('\n'));
		return out.toString();
	}

	private static void extensions(Stage stage) {
		// sempre: traz as conversões implícitas do 400 (int → uint), que a compatibilidade aceitava
		stage.extensions.add("#extension GL_ARB_gpu_shader5 : enable");
		EXTENSIONS.forEach((name, words) -> {
			if (stage.uses(words)) stage.extensions.add("#extension " + name + " : enable");
		});
	}

	private static String opaqueText(Variable v) {
		return (v.layout == null ? "" : "layout(" + v.layout + ") ") + v.qualifiers + "uniform " + v.type + " " + v.name + v.array + ";";
	}

	private static String interpolation(Variable a, Variable b) {
		String both = a.qualifiers + (b == null ? "" : b.qualifiers);
		String out = "";
		if (both.contains("flat") || a.type.matches("u?int|[iu]vec\\d")) out = "flat ";
		else if (both.contains("noperspective")) out = "noperspective ";
		return both.contains("centroid") ? out + "centroid " : out;
	}

	private static String declare(String qualifiers, String direction, Variable v, String name) {
		return qualifiers + direction + " " + v.type + " " + name + v.array + ";";
	}

	private static int components(String type) {
		return type.matches("[biu]?vec\\d") ? type.charAt(type.length() - 1) - '0' : 1;
	}

	private static String convert(String from, String to, String name) {
		if (from.startsWith("mat") || to.startsWith("mat")) return to + "(0)";
		int missing = components(to) - components(from);
		if (components(from) == 1 || missing <= 0) return to + "(" + name + ")";
		return to + "(" + name + ", 0" + ", 0".repeat(missing - 1) + ")";
	}

	public static Program translate(Geometry geometry, String vertexSource, String fragmentSource) {
		return translate(geometry, vertexSource, fragmentSource, null);
	}

	public static Program translate(Geometry geometry, String vertexSource, String fragmentSource, Game game) {
		Stage vertex = new Stage(vertexSource), fragment = new Stage(fragmentSource);
		Map<String, String[]> uniforms = new LinkedHashMap<>();
		Map<String, String> defaults = new LinkedHashMap<>();
		for (Stage stage : List.of(vertex, fragment)) {
			rename(stage);
			// antes das trocas: o código do pacote não pode esconder os nomes que os blocos e atributos do jogo usam
			if (game != null) game.reserved.forEach(n -> {
				if (stage.uses(n)) stage.rename(n, "stardust_l_" + n);
			});
			builtins(stage, geometry, stage == vertex);
		}
		// gl_Color lido no fragmento sem o vértice escrever gl_FrontColor: passa a cor do vértice
		if (fragment.uses("stardust_FrontColor") && !vertex.uses("stardust_FrontColor")) {
			vertex.rename("main", "stardust_body");
			vertex.add(0, "varying vec4 stardust_FrontColor;");
			vertex.add(vertex.segments.size(), "\nvoid main() { stardust_FrontColor = " + (geometry == Geometry.FULLSCREEN ? "vec4(1.0)" : "stardust_Color")
				+ "; stardust_body(); }\n");
		}
		for (Stage stage : List.of(vertex, fragment)) declarations(stage, uniforms, defaults);
		List<String> attributes = new ArrayList<>();
		Set<String> provided = game == null ? Set.of() : game.defines.keySet();
		String vertexHelpers = helpers(vertex, geometry, true, uniforms, attributes, provided);
		String fragmentHelpers = helpers(fragment, geometry, false, uniforms, new ArrayList<>(), provided);
		// no 330 o nome de um membro do bloco é global nos dois estágios
		for (Stage stage : List.of(vertex, fragment)) {
			Set<String> globals = stage.globals();
			for (String name : uniforms.keySet()) {
				if (globals.contains(name) && !stage.uniforms.contains(name)) stage.rename(name, "stardust_l_" + name);
			}
		}

		Map<String, Variable> outputs = new LinkedHashMap<>();
		vertex.variables.values().forEach(list -> list.forEach(v -> {
			if ("uniform".equals(v.kind)) v.text = opaqueText(v);
			else if ("in".equals(v.kind)) {
				v.text = declare("", "in", v, v.name);
				attributes.add(v.name);
			} else {
				outputs.put(v.name, v);
				v.text = declare(interpolation(v, null), "out", v, v.name);
			}
		}));
		Set<String> located = new LinkedHashSet<>();
		List<Variable> explicit = new ArrayList<>();
		List<Object[]> converted = new ArrayList<>();
		fragment.variables.values().forEach(list -> list.forEach(v -> {
			if ("uniform".equals(v.kind)) v.text = opaqueText(v);
			else if ("out".equals(v.kind)) explicit.add(v);
			else {
				Variable out = outputs.get(v.name);
				if (out == null) {
					v.text = v.type + " " + v.name + v.array + (v.array.isEmpty() && v.type.matches(NUMERIC) ? " = " + v.type + "(0);" : ";");
				} else if (out.type.equals(v.type) && out.array.equals(v.array)) {
					String qualifiers = interpolation(out, v);
					out.text = declare(qualifiers, "out", out, out.name);
					v.text = declare(qualifiers, "in", v, v.name);
				} else if (out.array.isEmpty() && v.array.isEmpty()) {
					// tipos diferentes não ligam: o varying ganha outro nome e o fragmento converte
					converted.add(new Object[] {out, v});
				} else {
					v.text = v.type + " " + v.name + v.array + ";";
				}
			}
		}));
		for (Object[] pair : converted) {
			Variable out = (Variable) pair[0], in = (Variable) pair[1];
			String name = "stardust_v_" + in.name, original = in.name;
			vertex.rename(original, name);
			out.name = name;
			out.text = declare(interpolation(out, in), "out", out, name);
			in.text = declare(interpolation(out, in), "in", out, name) + " " + in.type + " " + original + " = " + convert(out.type, in.type, name) + ";";
		}

		List<Integer> targets = fragment.targets != null ? fragment.targets : IntStream.range(0, 8).boxed().toList();
		int next = 0;
		for (Variable v : explicit) {
			Matcher numbered = Pattern.compile("outColor(\\d)").matcher(v.name);
			if (v.layout == null || !v.layout.contains("location")) {
				v.layout = "location = " + (numbered.matches() ? Integer.parseInt(numbered.group(1)) : next);
			}
			next++;
			if (game != null && game.locations != null) {
				Matcher at = Pattern.compile("location\\s*=\\s*(\\d+)").matcher(v.layout);
				int location = at.find() ? attachment(game.locations, targets, Integer.parseInt(at.group(1))) : -1;
				if (location < 0) {
					v.text = v.type + " " + v.name + v.array + ";"; // alvo que o passe não tem
					continue;
				}
				v.layout = "location = " + location;
			}
			v.text = "layout(" + v.layout + ") " + declare("", "out", v, v.name);
		}
		StringBuilder wrapper = new StringBuilder();
		if (fragment.uses("stardust_FragData")) {
			int count = fragment.targets != null ? targets.size() : 1;
			Pattern index = Pattern.compile("\\bstardust_FragData\\s*\\[\\s*([^\\]]*?)\\s*\\]");
			for (String s : fragment.segments) {
				Matcher m = index.matcher(s);
				while (m.find()) count = Math.max(count, m.group(1).matches("\\d") ? Integer.parseInt(m.group(1)) + 1 : 8);
			}
			if (game == null || game.locations == null) {
				fragmentHelpers += "layout(location = 0) out vec4 stardust_FragData[" + count + "];\n";
			} else {
				// cada saída vai para o anexo do seu colortex: no Vulkan não há como remapear fora do shader
				fragmentHelpers += "vec4 stardust_FragData[" + count + "];\n";
				StringBuilder copy = new StringBuilder();
				if (game.alphaRef >= 0) copy.append("\tif (stardust_FragData[0].a < ").append(game.alphaRef).append(") discard;\n");
				for (int n = 0; n < count; n++) {
					int location = attachment(game.locations, targets, n);
					if (location < 0) continue;
					fragmentHelpers += "layout(location = " + location + ") out vec4 stardust_Out" + n + ";\n";
					copy.append("\tstardust_Out").append(n).append(" = stardust_FragData[").append(n).append("];\n");
				}
				fragment.rename("main", "stardust_fragment");
				wrapper.append("\nvoid main() {\n\tstardust_fragment();\n").append(copy).append("}\n");
			}
		}

		int[] size = {0};
		List<Field> fields = layout(uniforms, size);
		String block = block(fields);
		if (vertex.uses("stardust_ftransform")) vertexHelpers += "vec4 stardust_ftransform() { return " + ftransform(geometry) + "; }\n";
		for (Stage stage : List.of(vertex, fragment)) extensions(stage);
		String fragmentShadow = shadow(fragment, true), vertexShadow = shadow(vertex, false);
		StringBuilder shared = new StringBuilder();
		if (game != null) {
			shared.append(game.blocks);
			game.defines.forEach((name, value) -> shared.append("#define ").append(name).append(' ').append(value).append('\n'));
		}
		return new Program(
			header("330 core", vertex) + block + shared + (game == null ? "" : game.inputs) + vertexHelpers + vertexShadow + "#line 1\n"
				+ vertex.body(),
			header("330 core", fragment) + block + shared + fragmentHelpers + fragmentShadow + "#line 1\n" + fragment.body() + wrapper,
			targets, fields, size[0], List.copyOf(attributes), defaults);
	}

	private static int attachment(int[] locations, List<Integer> targets, int output) {
		if (output >= targets.size()) return -1;
		int target = targets.get(output);
		return target < locations.length ? locations[target] : -1;
	}

	/** shadow2D e afins devolviam vec4; o texture() de um sampler de sombra devolve float. */
	private static String shadow(Stage stage, boolean bias) {
		StringBuilder out = new StringBuilder();
		if (stage.uses("stardust_shadow2D")) {
			out.append("vec4 stardust_shadow2D(sampler2DShadow s, vec3 p) { return vec4(texture(s, p)); }\n");
			if (bias) out.append("vec4 stardust_shadow2D(sampler2DShadow s, vec3 p, float b) { return vec4(texture(s, p, b)); }\n");
		}
		if (stage.uses("stardust_shadow2DLod")) out.append("vec4 stardust_shadow2DLod(sampler2DShadow s, vec3 p, float l) { return vec4(textureLod(s, p, l)); }\n");
		if (stage.uses("stardust_shadow2DProj")) out.append("vec4 stardust_shadow2DProj(sampler2DShadow s, vec4 p) { return vec4(textureProj(s, p)); }\n");
		return out.toString();
	}

	/** Compute fica em 430 nos dois modos; só muda o que o resto muda: nomes, funções antigas e o bloco de uniforms. */
	public static Compute translateCompute(String source) {
		Stage stage = new Stage(source);
		Map<String, String[]> uniforms = new LinkedHashMap<>();
		rename(stage);
		declarations(stage, uniforms, new LinkedHashMap<>());
		stage.variables.values().forEach(list -> list.forEach(v -> v.text = "uniform".equals(v.kind) ? opaqueText(v) : declare(v.qualifiers, v.kind, v, v.name)));
		Set<String> globals = stage.globals();
		for (String name : uniforms.keySet()) {
			if (globals.contains(name) && !stage.uniforms.contains(name)) stage.rename(name, "stardust_l_" + name);
		}
		int[] size = {0};
		List<Field> fields = layout(uniforms, size);
		return new Compute(header("430 core", stage) + block(fields) + shadow(stage, false) + "#line 1\n" + stage.body(), fields, size[0]);
	}
}
