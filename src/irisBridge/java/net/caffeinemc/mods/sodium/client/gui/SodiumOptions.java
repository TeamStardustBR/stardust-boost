package net.caffeinemc.mods.sodium.client.gui;

public final class SodiumOptions {
	public final PerformanceSettings performance = new PerformanceSettings();

	public static void writeToDisk(SodiumOptions options) {}

	public static final class PerformanceSettings {
		public boolean useNoErrorGLContext = false;
	}
}
