package br.com.teamstardust.boost;

import net.minecraft.client.Minecraft;

/**
 * Decide, a cada quadro, se o HUD já montado na GPU pode ser redesenhado como está.
 * O mundo é sempre renderizado; só a montagem do HUD fica limitada a 60 vezes por segundo.
 */
public final class HudCache {
	private static final long REFRESH_NANOS = 1_000_000_000L / 60;

	private static boolean reuse;
	private static boolean valid;
	private static long builtAt;
	private static int width, height, guiScale;

	private HudCache() {}

	/** Chamado uma vez por quadro, antes de o jogo coletar o HUD. */
	public static boolean beginFrame(Minecraft mc, boolean inLevel) {
		var window = mc.getWindow();
		boolean cacheable = StardustBoost.enabled && inLevel && mc.screen == null && mc.getOverlay() == null;
		long now = System.nanoTime();
		reuse = cacheable && valid && now - builtAt < REFRESH_NANOS
			&& width == window.getWidth() && height == window.getHeight() && guiScale == window.getGuiScale();
		if (!reuse) {
			valid = cacheable;
			builtAt = now;
			width = window.getWidth();
			height = window.getHeight();
			guiScale = window.getGuiScale();
		}
		return reuse;
	}

	public static boolean reusing() {
		return reuse;
	}
}
