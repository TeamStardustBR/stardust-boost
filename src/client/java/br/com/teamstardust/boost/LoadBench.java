package br.com.teamstardust.boost;

import java.util.Arrays;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkTrackingView;

/**
 * Mede quanto demora para o terreno em volta aparecer depois de um teleporte (-Dstardust.bench.load=lugares).
 * Primeiro em lugares novos (gera), depois nos mesmos (lê do disco), alternando sem e com o mod.
 */
final class LoadBench {
	private static final long TIMEOUT = 60_000_000_000L, SETTLE = 2_000_000_000L;
	private static final int BASE_X = 100_000 + 5000 * Integer.getInteger("stardust.bench.load.start", 0);

	private final int places;
	private final double[][] all = new double[4][]; // novo sem, novo com, disco sem, disco com
	private int step = -1;
	private long start, half, received, waitUntil;
	private boolean moved;

	LoadBench(int places) {
		this.places = places;
		Arrays.setAll(all, i -> new double[0]);
	}

	/** Uma vez por quadro. @return true quando terminou */
	boolean frame(Minecraft mc) {
		long now = System.nanoTime();
		if (step < 0 || waitUntil != 0) {
			if (step >= 0 && now < waitUntil) return false;
			waitUntil = 0;
			if (++step == places * 2) {
				report();
				return true;
			}
			// na releitura o par se inverte, para nenhum lado ficar sempre com o terreno mais leve
			StardustBoost.chunks = on();
			mc.player.connection.sendCommand("tp @s " + x() + " 200 0");
			start = now;
			half = received = 0;
			moved = false;
			return false;
		}
		if (!moved) {
			moved = Math.abs(mc.player.getX() - x()) < 8;
			return false;
		}
		int cx = SectionPos.blockToSectionCoord(mc.player.getX()), cz = SectionPos.blockToSectionCoord(mc.player.getZ());
		int distance = mc.options.getEffectiveRenderDistance(), total = 0, loaded = 0;
		for (int x = cx - distance; x <= cx + distance; x++) for (int z = cz - distance; z <= cz + distance; z++) {
			if (!ChunkTrackingView.isInViewDistance(cx, cz, distance, x, z)) continue;
			total++;
			if (mc.level.getChunkSource().getChunk(x, z, false) != null) loaded++;
		}
		if (half == 0 && loaded * 2 >= total) half = now;
		if (received == 0 && loaded == total) received = now;
		boolean timeout = now - start > TIMEOUT;
		if ((received == 0 || !meshed(mc)) && !timeout) return false;
		double seconds = (now - start) / 1e9;
		StardustBoost.LOGGER.info(String.format(Locale.ROOT, "BENCH carga %s %s: metade %.2f s, todos os %d chunks %.2f s, desenhado %.2f s%s",
			step < places ? "nova" : "disco", on() ? "com" : "sem", (half - start) / 1e9, total, (received - start) / 1e9, seconds, timeout ? " (tempo esgotado: " + loaded + " chunks)" : ""));
		int kind = (step < places ? 0 : 2) + (on() ? 1 : 0);
		all[kind] = Arrays.copyOf(all[kind], all[kind].length + 1);
		all[kind][all[kind].length - 1] = seconds;
		waitUntil = now + SETTLE;
		return false;
	}

	private boolean on() {
		return (step + (step >= places ? 1 : 0)) % 2 == 1;
	}

	private int x() {
		return BASE_X + step % places * 5000;
	}

	private static boolean meshed(Minecraft mc) {
		if (!mc.levelRenderer.hasRenderedAllSections()) return false;
		for (var section : mc.levelRenderer.getVisibleSections()) {
			if (section.isDirty() || section.getSectionMesh() == CompiledSectionMesh.UNCOMPILED) return false;
		}
		return true;
	}

	private void report() {
		String[] names = {"nova sem", "nova com", "disco sem", "disco com"};
		for (int i = 0; i < 4; i++) {
			Arrays.sort(all[i]);
			StardustBoost.LOGGER.info(String.format(Locale.ROOT, "BENCH mediana %s: %.2f s", names[i], all[i].length == 0 ? Double.NaN : all[i][all[i].length / 2]));
		}
		StardustBoost.chunks = true;
	}
}
