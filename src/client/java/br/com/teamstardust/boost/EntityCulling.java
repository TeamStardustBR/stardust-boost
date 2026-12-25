package br.com.teamstardust.boost;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Pula entidades e blocos com modelo próprio (baús, placas) escondidos atrás de blocos opacos.
 * As linhas são traçadas em outra thread; sem resposta recente, desenha.
 */
public final class EntityCulling {
	private static final long MAX_AGE = 100_000_000L;
	/** Menor que a folga das caixas, então a resposta ainda vale depois deste movimento. */
	private static final double MAX_MOVE = 0.25;

	private record Candidate(Object target, AABB box) {}

	private record Results(ClientLevel level, Vec3 camera, long time, Map<Object, AABB> hidden) {}

	private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "Stardust entity culling");
		thread.setDaemon(true);
		thread.setPriority(Thread.NORM_PRIORITY - 1);
		return thread;
	});

	private static volatile Results results;
	private static volatile boolean busy;
	private static List<Candidate> candidates = new ArrayList<>();
	private static boolean usable;
	/** Para o benchmark confirmar que o corte rodou. */
	static long tested, skipped;

	private EntityCulling() {}

	/** Só na thread de renderização. A caixa deve ter pelo menos 0,5 de folga em volta do modelo. */
	public static boolean hidden(Object target, AABB box) {
		if (!StardustBoost.enabled || !StardustBoost.entities) return false;
		tested++;
		candidates.add(new Candidate(target, box));
		if (!usable) return false;
		AABB seen = results.hidden.get(target);
		if (seen == null || Math.abs(seen.minX - box.minX) > MAX_MOVE || Math.abs(seen.minY - box.minY) > MAX_MOVE || Math.abs(seen.minZ - box.minZ) > MAX_MOVE
				|| Math.abs(seen.maxX - box.maxX) > MAX_MOVE || Math.abs(seen.maxY - box.maxY) > MAX_MOVE || Math.abs(seen.maxZ - box.maxZ) > MAX_MOVE) return false;
		skipped++;
		return true;
	}

	/** Antes de o jogo escolher as entidades do quadro. */
	public static void beginFrame(Vec3 camera) {
		ClientLevel level = Minecraft.getInstance().level;
		if (!busy && !candidates.isEmpty() && level != null) {
			busy = true;
			List<Candidate> batch = candidates;
			candidates = new ArrayList<>(batch.size());
			WORKER.execute(() -> trace(level, camera, batch));
		} else {
			candidates.clear();
		}
		Results r = results;
		usable = r != null && r.level == level && System.nanoTime() - r.time < MAX_AGE && r.camera.distanceToSqr(camera) < MAX_MOVE * MAX_MOVE;
	}

	private static void trace(ClientLevel level, Vec3 camera, List<Candidate> batch) {
		try {
			long time = System.nanoTime();
			Blocks blocks = new Blocks(level);
			Map<Object, AABB> hidden = new IdentityHashMap<>();
			for (Candidate c : batch) {
				if (Occlusion.hidden(camera.x, camera.y, camera.z, c.box, blocks)) hidden.put(c.target, c.box);
			}
			results = new Results(level, camera, time, hidden);
		} catch (RuntimeException e) { // o mundo mudou durante a leitura
			results = null;
		} finally {
			busy = false;
		}
	}

	/** Lê o mundo fora da thread principal: um valor defasado se corrige na próxima passada. */
	private static final class Blocks implements Occlusion.Opaque {
		private final ClientLevel level;
		private LevelChunk chunk;
		private int chunkX = Integer.MIN_VALUE, chunkZ;

		Blocks(ClientLevel level) {
			this.level = level;
		}

		@Override
		public boolean at(int x, int y, int z) {
			if (level.isOutsideBuildHeight(y)) return false;
			int cx = SectionPos.blockToSectionCoord(x), cz = SectionPos.blockToSectionCoord(z);
			if (cx != chunkX || cz != chunkZ) {
				chunk = level.getChunkSource().getChunkNow(cx, cz);
				chunkX = cx;
				chunkZ = cz;
			}
			if (chunk == null) return false;
			var section = chunk.getSection(chunk.getSectionIndex(y));
			return !section.hasOnlyAir() && section.getBlockState(x & 15, y & 15, z & 15).isSolidRender();
		}
	}
}
