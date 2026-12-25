package net.caffeinemc.mods.sodium.client.services;

import net.fabricmc.loader.api.FabricLoader;

public interface PlatformRuntimeInformation {
	static PlatformRuntimeInformation getInstance() {
		return () -> FabricLoader.getInstance().isDevelopmentEnvironment();
	}

	boolean isDevelopmentEnvironment();
}
