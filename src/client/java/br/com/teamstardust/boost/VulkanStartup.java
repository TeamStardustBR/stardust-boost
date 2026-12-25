package br.com.teamstardust.boost;

import br.com.teamstardust.boost.vulkan.BackendChoice;
import br.com.teamstardust.boost.vulkan.VulkanBackend;
import com.mojang.blaze3d.systems.GpuBackend;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;

/** Escolhe o backend na abertura do jogo. {@link VulkanBackend} só é carregado se o Vulkan for pedido. */
public final class VulkanStartup {
	private static boolean chosen;

	private VulkanStartup() {}

	public static GpuBackend[] backends(GpuBackend[] vanilla) {
		FabricLoader loader = FabricLoader.getInstance();
		Path config = loader.getConfigDir().resolve("stardust-boost.properties");
		// existe enquanto um início em Vulkan não chega ao primeiro quadro
		Path marker = loader.getConfigDir().resolve("stardust-boost-vulkan.starting");
		boolean failedStart = Files.exists(marker);
		BackendChoice choice = BackendChoice.decide(BackendChoice.configured(config, System.getProperty("stardust.backend")),
			loader.isModLoaded("iris"), failedStart);
		if (!choice.vulkan()) {
			if (choice.reason() != null) StardustBoost.LOGGER.warn("Usando OpenGL: {}", choice.reason());
			if (choice.reason() != null) delete(marker);
			return vanilla;
		}
		String problem = VulkanBackend.unavailable();
		if (problem != null) {
			StardustBoost.LOGGER.warn("Vulkan indisponível, usando OpenGL: {}", problem);
			return vanilla;
		}
		try {
			Files.createDirectories(marker.getParent());
			Files.write(marker, new byte[0]);
		} catch (IOException e) {
			StardustBoost.LOGGER.warn("Não foi possível criar {}", marker, e);
		}
		chosen = true;
		StardustBoost.LOGGER.info("Iniciando com Vulkan");
		GpuBackend[] backends = new GpuBackend[vanilla.length + 1];
		backends[0] = new VulkanBackend(() -> delete(marker));
		System.arraycopy(vanilla, 0, backends, 1, vanilla.length);
		return backends;
	}

	public static boolean keepGlfw() {
		return chosen && VulkanBackend.keepGlfw;
	}

	private static void delete(Path file) {
		try {
			Files.deleteIfExists(file);
		} catch (IOException e) {
			StardustBoost.LOGGER.warn("Não foi possível apagar {}", file, e);
		}
	}
}
