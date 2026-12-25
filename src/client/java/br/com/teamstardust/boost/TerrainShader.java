package br.com.teamstardust.boost;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Deriva o shader de terreno carregado: posição e visibilidade da seção vêm de um atributo por instância. */
public final class TerrainShader {
	private static final Pattern BLOCK = Pattern.compile("uniform\\s+ChunkSection\\s*\\{([^}]*)\\}\\s*;");
	private static final Pattern VISIBILITY = Pattern.compile("\\bChunkVisibility\\b");
	private static final Pattern POSITION = Pattern.compile("\\bChunkPosition\\b");
	private static final Pattern MAIN = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void\\s*)?\\)\\s*\\{");

	private TerrainShader() {}

	/** @return null se o fonte não tiver o formato esperado (o jogo segue pelo caminho original) */
	public static String derive(String source, boolean vertex) {
		Matcher block = BLOCK.matcher(source);
		if (!block.find()) return null;
		String body = block.group(1);
		if (!VISIBILITY.matcher(body).find() || !POSITION.matcher(body).find()) return null;
		// só os nomes mudam: o layout std140 do bloco continua o mesmo
		body = POSITION.matcher(VISIBILITY.matcher(body).replaceFirst("stardust_unusedVisibility")).replaceFirst("stardust_unusedPosition");
		String declarations = vertex
			? "\nlayout(location = 10) in ivec4 stardust_Section;\nflat out float stardust_visibility;\n#define ChunkPosition stardust_Section.xyz\n"
			: "\nflat in float stardust_visibility;\n";
		String result = source.substring(0, block.start(1)) + body + source.substring(block.end(1), block.end())
			+ declarations + "#define ChunkVisibility stardust_visibility\n" + source.substring(block.end());
		if (!vertex) return result;
		Matcher main = MAIN.matcher(result);
		if (!main.find()) return null;
		return result.substring(0, main.end()) + "\n\tstardust_visibility = intBitsToFloat(stardust_Section.w);" + result.substring(main.end());
	}
}
