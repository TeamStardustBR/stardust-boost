package br.com.teamstardust.boost.shaders;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Um shader pack (zip ou pasta) no formato Iris/OptiFine: arquivos, includes, opções e shaders.properties. */
public final class ShaderPack implements Closeable {
	/** Os arquivos que existem para um programa; os ausentes são nulos. */
	public record ProgramFiles(String name, String vertex, String fragment, String compute) {}

	private static final int MAX_FILE = 4 << 20;
	private static final int MAX_EXPANDED = 16 << 20;
	private static final int MAX_DEPTH = 32;
	private static final Pattern PROGRAM = Pattern.compile("((?:shadowcomp|shadow|setup|begin|prepare|deferred|composite|final|gbuffers_)\\w*)\\.(vsh|fsh|csh)");
	private static final Pattern INCLUDE = Pattern.compile("\\s*#\\s*include\\s+[\"<]([^\">]+)[\">].*");
	private static final Pattern DEFINE = Pattern.compile("(\\s*)(//+\\s*)?#\\s*define\\s+(\\w+)(?:[ \\t]+((?:[^/\\s]|/(?!/))+))?([ \\t]*(?://.*)?)");
	private static final Pattern CONST = Pattern.compile("(\\s*const\\s+(?:int|float|bool)\\s+(\\w+)\\s*=\\s*)([^;]+?)(\\s*;\\s*//.*\\[.*)");

	private final FileSystem zip;
	private final Path shaders;

	private ShaderPack(FileSystem zip, Path shaders) {
		this.zip = zip;
		this.shaders = shaders;
	}

	public static ShaderPack open(Path path) throws IOException {
		FileSystem zip = Files.isDirectory(path) ? null : FileSystems.newFileSystem(path, Map.of());
		Path root = (zip == null ? path : zip.getPath("/")).toAbsolutePath();
		Path shaders = root.resolve("shaders");
		if (!Files.isDirectory(shaders)) {
			// zips feitos da pasta do pacote têm um nível a mais
			try (var children = Files.list(root)) {
				shaders = children.map(c -> c.resolve("shaders")).filter(Files::isDirectory).findFirst().orElse(null);
			}
		}
		if (shaders == null) {
			if (zip != null) zip.close();
			throw new IOException("sem pasta shaders/: " + path);
		}
		return new ShaderPack(zip, shaders.normalize());
	}

	@Override
	public void close() throws IOException {
		if (zip != null) zip.close();
	}

	private Path resolve(Path base, String name) throws IOException {
		Path file = (name.startsWith("/") ? shaders.resolve(name.substring(1)) : base.resolve(name)).normalize();
		if (!file.startsWith(shaders)) throw new IOException("caminho fora de shaders/: " + name);
		return file;
	}

	private static String read(Path file) throws IOException {
		try (InputStream in = Files.newInputStream(file)) {
			byte[] bytes = in.readNBytes(MAX_FILE + 1);
			if (bytes.length > MAX_FILE) throw new IOException("arquivo grande demais: " + file);
			return new String(bytes, StandardCharsets.UTF_8).replace("\r", "").replace("\uFEFF", "");
		}
	}

	/** Texto de um arquivo de shaders/, ou nulo se não existe. */
	public String text(String name) throws IOException {
		Path file = resolve(shaders, name);
		return Files.isRegularFile(file) ? read(file) : null;
	}

	/** Um arquivo binário de shaders/ (textura do pacote), ou nulo se não existe. */
	public byte[] bytes(String name) throws IOException {
		Path file = resolve(shaders, name);
		if (!Files.isRegularFile(file)) return null;
		try (InputStream in = Files.newInputStream(file)) {
			byte[] bytes = in.readNBytes(MAX_EXPANDED + 1);
			if (bytes.length > MAX_EXPANDED) throw new IOException("arquivo grande demais: " + file);
			return bytes;
		}
	}

	/** Fonte com os includes expandidos e as opções aplicadas. */
	public String source(String name, Map<String, String> overrides) throws IOException {
		StringBuilder out = new StringBuilder();
		expand(resolve(shaders, name), new ArrayDeque<>(), out, overrides);
		return out.toString();
	}

	private void expand(Path file, ArrayDeque<Path> stack, StringBuilder out, Map<String, String> overrides) throws IOException {
		stack.push(file);
		boolean comment = false;
		for (String line : read(file).split("\n", -1)) {
			Matcher include = comment || line.indexOf('#') < 0 ? null : INCLUDE.matcher(line);
			if (include != null && include.matches()) {
				Path target = resolve(file.getParent(), include.group(1));
				// #error em vez de exceção: o include pode estar num ramo #if que não vale
				if (!Files.isRegularFile(target)) out.append("#error include ausente: ").append(include.group(1)).append('\n');
				else if (stack.contains(target)) out.append("#error include em ciclo: ").append(include.group(1)).append('\n');
				else if (stack.size() >= MAX_DEPTH) throw new IOException("includes fundos demais em " + file);
				else expand(target, stack, out, overrides);
			} else {
				out.append(comment || overrides.isEmpty() ? line : override(line, overrides)).append('\n');
				comment = endsInComment(line, comment);
			}
			if (out.length() > MAX_EXPANDED) throw new IOException("fonte expandida grande demais: " + file);
		}
		stack.pop();
	}

	private static boolean endsInComment(String line, boolean comment) {
		// a maioria das linhas não tem barra nenhuma
		if (line.indexOf('/') < 0) return comment;
		for (int i = 0; i + 1 < line.length(); i++) {
			char c = line.charAt(i), next = line.charAt(i + 1);
			if (comment ? c == '*' && next == '/' : c == '/' && next == '*') {
				comment = !comment;
				i++;
			} else if (!comment && c == '/' && next == '/') {
				break;
			}
		}
		return comment;
	}

	private static String override(String line, Map<String, String> overrides) {
		Matcher m = DEFINE.matcher(line);
		if (m.matches()) {
			String value = overrides.get(m.group(3));
			if (value == null) return line;
			if (m.group(4) == null) return m.group(1) + (value.equals("true") ? "" : "//") + "#define " + m.group(3) + m.group(5);
			return m.group(1) + "#define " + m.group(3) + " " + value + m.group(5);
		}
		m = CONST.matcher(line);
		return m.matches() && overrides.containsKey(m.group(2)) ? m.group(1) + overrides.get(m.group(2)) + m.group(4) : line;
	}

	/** Opções #define ativas: nome e valor (vazio nas booleanas). É o que o shaders.properties enxerga. */
	public Map<String, String> options(Map<String, String> overrides) throws IOException {
		Map<String, String> on = new LinkedHashMap<>();
		Set<String> off = new HashSet<>();
		List<Path> files;
		try (Stream<Path> walk = Files.walk(shaders)) {
			files = walk.filter(f -> f.toString().matches(".*\\.(glsl|vsh|fsh|csh)")).sorted().toList();
		} catch (UncheckedIOException e) {
			throw e.getCause();
		}
		for (Path file : files) {
			boolean comment = false;
			for (String line : read(file).split("\n")) {
				Matcher m = comment ? null : DEFINE.matcher(override(line, overrides));
				comment = endsInComment(line, comment);
				if (m == null || !m.matches()) continue;
				boolean choices = m.group(5).contains("[");
				if (m.group(4) != null && !choices) continue; // macro comum, não é opção
				if (m.group(2) != null) off.add(m.group(3));
				else on.putIfAbsent(m.group(3), m.group(4) == null ? "" : m.group(4));
			}
		}
		// shortcut: opção booleana ligada num arquivo e comentada noutro conta como desligada; seguir os #if se algum pacote precisar
		off.forEach(name -> on.remove(name, ""));
		return on;
	}

	/** Pasta da dimensão ("world0/") ou "" para a raiz. */
	public String folder(String dimension) throws IOException {
		String properties = text("dimension.properties");
		String found = null;
		if (properties != null) {
			for (String line : properties.replaceAll("\\\\\n", " ").split("\n")) {
				int equals = line.indexOf('=');
				if (!line.startsWith("dimension.") || equals < 0) continue;
				List<String> ids = List.of(line.substring(equals + 1).trim().split("\\s+"));
				String folder = line.substring("dimension.".length(), equals).trim();
				if (ids.contains(dimension)) return exists(folder);
				if (ids.contains("*")) found = folder;
			}
		} else {
			found = switch (dimension) {
				case "minecraft:overworld" -> "world0";
				case "minecraft:the_nether" -> "world-1";
				case "minecraft:the_end" -> "world1";
				default -> null;
			};
		}
		return found == null ? "" : exists(found);
	}

	private String exists(String folder) throws IOException {
		return Files.isDirectory(resolve(shaders, folder)) ? folder + "/" : "";
	}

	/** Programas de uma pasta (de {@link #folder}). Pasta de dimensão não herda arquivos da raiz. */
	public Collection<ProgramFiles> programs(String folder) throws IOException {
		Map<String, String[]> found = new LinkedHashMap<>();
		try (var files = Files.list(resolve(shaders, folder.isEmpty() ? "." : folder))) {
			for (Path file : files.sorted().toList()) {
				Matcher m = PROGRAM.matcher(file.getFileName().toString());
				if (!m.matches()) continue;
				int stage = switch (m.group(2)) {
					case "vsh" -> 0;
					case "fsh" -> 1;
					default -> 2;
				};
				found.computeIfAbsent(m.group(1), k -> new String[3])[stage] = folder + m.group();
			}
		}
		List<ProgramFiles> programs = new ArrayList<>();
		found.forEach((name, f) -> programs.add(new ProgramFiles(folder + name, f[0], f[1], f[2])));
		return programs;
	}
}
