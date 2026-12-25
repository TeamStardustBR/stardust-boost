package net.caffeinemc.mods.sodium.client;

import net.caffeinemc.mods.sodium.client.gui.SodiumOptions;

/** O Iris só lê isto com enableDebugOptions=true. */
public final class SodiumClientMod {
	private static final SodiumOptions OPTIONS = new SodiumOptions();

	public static SodiumOptions options() {
		return OPTIONS;
	}
}
