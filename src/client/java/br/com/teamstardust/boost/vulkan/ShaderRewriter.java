package br.com.teamstardust.boost.vulkan;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Adapta o GLSL 330 (já pré-processado) às regras do Vulkan: tudo que o OpenGL liga por nome ganha um número.
 * Lógica pura; supõe declarações sem comentários e sem blocos de interface entre estágios.
 */
public final class ShaderRewriter {
	/** Atributo por instância do terreno próprio, declarado com {@code location} explícita. */
	public static final int SECTION_LOCATION = 10;

	public enum Kind { UNIFORM_BUFFER, SAMPLER, TEXEL_BUFFER, STORAGE_IMAGE, STORAGE_BUFFER }

	/** A posição na lista é o {@code binding}. */
	public record Binding(String name, Kind kind) {}

	public record Program(String vertex, String fragment, List<Binding> bindings, boolean sectionAttribute) {}

	private static final Pattern VERSION = Pattern.compile("(?m)^[ \\t]*#[ \\t]*version\\b.*$");
	private static final Pattern IN_OUT = Pattern.compile("(?m)(?:^|(?<=[;{}]))[ \\t]*(?:layout\\s*\\(([^)]*)\\)\\s*)?"
		+ "((?:(?:flat|smooth|noperspective|centroid|invariant)\\s+)*)\\b(in|out)\\s+((?:(?:lowp|mediump|highp)\\s+)?\\w+)\\s+"
		+ "(\\w+(?:\\s*\\[\\s*\\d*\\s*\\])?(?:\\s*,\\s*\\w+(?:\\s*\\[\\s*\\d*\\s*\\])?)*)\\s*;");
	private static final Pattern NAME = Pattern.compile("(\\w+)(?:\\s*\\[\\s*(\\d*)\\s*\\])?");
	private static final Pattern BLOCK = Pattern.compile("(?:layout\\s*\\(([^)]*)\\)\\s*)?\\buniform\\s+(\\w+)\\s*\\{");
	private static final String MEMORY = "((?:(?:coherent|volatile|restrict|readonly|writeonly)\\s+)*)";
	/** sampler ou imagem; o formato da imagem no layout é mantido */
	private static final Pattern SAMPLER = Pattern.compile("(?:layout\\s*\\(([^)]*)\\)\\s*)?" + MEMORY
		+ "\\buniform\\s+((?:(?:coherent|volatile|restrict|readonly|writeonly|lowp|mediump|highp)\\s+)*)([iu]?(?:sampler|image)\\w+)\\s+(\\w+)(\\s*\\[\\s*\\d+\\s*\\])?\\s*;");
	private static final Pattern BUFFER = Pattern.compile("(?:layout\\s*\\(([^)]*)\\)\\s*)?" + MEMORY + "\\bbuffer\\s+(\\w+)\\s*\\{");
	private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void\\s*)?\\)");

	private ShaderRewriter() {}

	/** @param attributes nomes do formato de vértice; a posição é a {@code location} */
	public static Program rewrite(String vertex, String fragment, List<String> attributes) {
		Map<String, Integer> varyings = new LinkedHashMap<>();
		int[] next = {0};
		Map<String, Integer> structs = structs(vertex);
		boolean[] section = {false};
		vertex = declarations(vertex, d -> {
			if (d.layout != null && d.layout.contains("location")) {
				section[0] |= d.layout.matches(".*location\\s*=\\s*" + SECTION_LOCATION + "\\b.*");
				return null;
			}
			if (d.direction.equals("in")) {
				int location = attributes.indexOf(d.name);
				return location >= 0 ? d.at(location) : d.asGlobal();
			}
			int location = next[0];
			varyings.put(d.name, location);
			next[0] += d.slots(structs);
			return d.at(location);
		});
		int[] output = {0};
		fragment = declarations(fragment, d -> {
			if (d.layout != null && d.layout.contains("location")) return null;
			if (d.direction.equals("out")) return d.at(output[0]++);
			Integer location = varyings.get(d.name);
			return location != null ? d.at(location) : d.asGlobal();
		});

		Map<String, Binding> bindings = new LinkedHashMap<>();
		vertex = resources(vertex, bindings);
		fragment = resources(fragment, bindings);

		return new Program(finish(vertex, true), finish(fragment, false), List.copyOf(bindings.values()), section[0]);
	}

	/** Compute só tem recursos a numerar; o resultado vai no campo {@code vertex}. */
	public static Program rewriteCompute(String source) {
		Map<String, Binding> bindings = new LinkedHashMap<>();
		source = VERSION.matcher(resources(source, bindings)).replaceFirst("#version 450");
		return new Program(source, null, List.copyOf(bindings.values()), false);
	}

	private record Declaration(String layout, String qualifiers, String direction, String type, String name, String array) {
		String at(int location) {
			return "layout(location = " + location + ") " + qualifiers + direction + " " + type + " " + name + array + ";";
		}

		/** Sem par no outro lado: no OpenGL o valor padrão, aqui uma variável comum. */
		String asGlobal() {
			String base = type.substring(type.lastIndexOf(' ') + 1);
			String value = base.equals("vec4") ? "vec4(0.0, 0.0, 0.0, 1.0)" : base + "(0)";
			return type + " " + name + array + (array.isEmpty() ? " = " + value : "") + ";";
		}

		int slots(Map<String, Integer> structs) {
			return ShaderRewriter.slots(type.substring(type.lastIndexOf(' ') + 1), array, structs);
		}
	}

	private static int slots(String type, String array, Map<String, Integer> structs) {
		int columns = type.startsWith("mat") ? type.charAt(3) - '0' : structs.getOrDefault(type, 1);
		Matcher length = Pattern.compile("\\d+").matcher(array);
		return columns * (length.find() ? Integer.parseInt(length.group()) : 1);
	}

	/** Um varying que é struct ocupa a soma das posições dos membros. */
	private static Map<String, Integer> structs(String source) {
		Map<String, Integer> structs = new LinkedHashMap<>();
		Matcher struct = Pattern.compile("\\bstruct\\s+(\\w+)\\s*\\{([^}]*)\\}").matcher(source);
		while (struct.find()) {
			int total = 0;
			for (String member : struct.group(2).split(";")) {
				Matcher m = Pattern.compile("(?s)\\s*(?:(?:lowp|mediump|highp)\\s+)?(\\w+)(\\s*\\[\\s*\\d+\\s*\\])?\\s+(.*)").matcher(member);
				if (!m.matches()) continue;
				for (String name : m.group(3).split(",")) {
					String array = m.group(2) != null ? m.group(2) : name.substring(Math.max(0, name.indexOf('[')));
					total += slots(m.group(1), name.contains("[") || m.group(2) != null ? array : "", structs);
				}
			}
			structs.put(struct.group(1), total);
		}
		return structs;
	}

	/** @param replace devolve o novo texto da declaração, ou nulo para mantê-la */
	private static String declarations(String source, Function<Declaration, String> replace) {
		return IN_OUT.matcher(source).replaceAll(m -> {
			List<String> out = new ArrayList<>();
			Matcher names = NAME.matcher(m.group(5));
			while (names.find()) {
				String array = names.group(2) == null ? "" : "[" + names.group(2) + "]";
				String text = replace.apply(new Declaration(m.group(1), m.group(2), m.group(3), m.group(4), names.group(1), array));
				if (text == null) return Matcher.quoteReplacement(m.group());
				out.add(text);
			}
			return Matcher.quoteReplacement(String.join(" ", out));
		});
	}

	private static String resources(String source, Map<String, Binding> bindings) {
		source = BLOCK.matcher(source).replaceAll(m -> {
			int binding = binding(bindings, m.group(2), Kind.UNIFORM_BUFFER);
			String layout = m.group(1) == null || m.group(1).isBlank() ? "std140" : m.group(1);
			return "layout(" + layout + ", set = 0, binding = " + binding + ") uniform " + m.group(2) + " {";
		});
		source = BUFFER.matcher(source).replaceAll(m -> {
			int binding = binding(bindings, m.group(3), Kind.STORAGE_BUFFER);
			return "layout(" + keep(m.group(1), "std430") + "set = 0, binding = " + binding + ") " + m.group(2) + "buffer " + m.group(3) + " {";
		});
		return SAMPLER.matcher(source).replaceAll(m -> {
			Kind kind = m.group(4).contains("image") ? Kind.STORAGE_IMAGE : m.group(4).endsWith("samplerBuffer") ? Kind.TEXEL_BUFFER : Kind.SAMPLER;
			String array = m.group(6) == null ? "" : m.group(6);
			return "layout(" + keep(m.group(1), "") + "set = 0, binding = " + binding(bindings, m.group(5), kind) + ") " + m.group(2)
				+ "uniform " + m.group(3) + m.group(4) + " " + m.group(5) + array + ";";
		});
	}

	/** O que o layout já dizia (std430, rgba16f...), menos os números que o OpenGL tinha dado. */
	private static String keep(String layout, String fallback) {
		String kept = layout == null ? "" : java.util.Arrays.stream(layout.split(",")).map(String::strip)
			.filter(q -> !q.matches("(binding|set)\\s*=.*")).collect(java.util.stream.Collectors.joining(", "));
		if (kept.isEmpty()) kept = fallback;
		return kept.isEmpty() ? "" : kept + ", ";
	}

	private static int binding(Map<String, Binding> bindings, String name, Kind kind) {
		bindings.putIfAbsent(name, new Binding(name, kind));
		return List.copyOf(bindings.keySet()).indexOf(name);
	}

	private static String finish(String source, boolean vertex) {
		source = VERSION.matcher(source).replaceFirst("#version 450");
		source = source.replaceAll("\\bgl_VertexID\\b", "gl_VertexIndex").replaceAll("\\bgl_InstanceID\\b", "gl_InstanceIndex");
		if (!vertex) return source;
		// z do OpenGL vai de -w a w; o do Vulkan, de 0 a w. Envolver o main cobre returns no meio dele.
		return MAIN.matcher(source).replaceFirst("void stardust_main()")
			+ "\nvoid main() {\n\tstardust_main();\n\tgl_Position.z = (gl_Position.z + gl_Position.w) * 0.5;\n}\n";
	}
}
