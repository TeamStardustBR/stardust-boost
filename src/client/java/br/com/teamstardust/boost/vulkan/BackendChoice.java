package br.com.teamstardust.boost.vulkan;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Decide o backend antes de qualquer classe do LWJGL Vulkan carregar. */
public record BackendChoice(boolean vulkan, String reason) {
	/**
	 * @param configured valor de {@code backend} na propriedade de sistema ou no arquivo, ou nulo
	 * @param failedStart o último início em Vulkan não chegou ao primeiro quadro
	 */
	public static BackendChoice decide(String configured, boolean irisLoaded, boolean failedStart) {
		if (configured == null || !configured.trim().equalsIgnoreCase("vulkan")) return new BackendChoice(false, null);
		if (irisLoaded) return new BackendChoice(false, "Iris instalado, que só funciona em OpenGL");
		if (failedStart) return new BackendChoice(false, "o último início em Vulkan não chegou ao primeiro quadro; o próximo tenta Vulkan de novo");
		return new BackendChoice(true, null);
	}

	/** A propriedade de sistema {@code stardust.backend} vale mais que o arquivo. */
	public static String configured(Path file, String property) {
		if (property != null) return property;
		if (!Files.isRegularFile(file)) return null;
		Properties properties = new Properties();
		try (Reader reader = Files.newBufferedReader(file)) {
			properties.load(reader);
		} catch (IOException | IllegalArgumentException e) {
			return null;
		}
		return properties.getProperty("backend");
	}
}
