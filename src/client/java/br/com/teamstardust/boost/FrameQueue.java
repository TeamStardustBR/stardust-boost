package br.com.teamstardust.boost;

import com.mojang.blaze3d.buffers.GpuFence;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.ArrayDeque;

/**
 * Deixa no máximo dois quadros na fila da placa. Sem limite o driver enche a fila e para o jogo de uma vez só,
 * por vários milissegundos, sempre que outro programa (a área de trabalho, por exemplo) ocupa a placa.
 */
public final class FrameQueue {
	private static final int AHEAD = 2;
	private static final ArrayDeque<GpuFence> FENCES = new ArrayDeque<>();

	private FrameQueue() {}

	/** Depois de o quadro ir para a tela. O backend Vulkan próprio já limita os quadros dele. */
	public static void endFrame() {
		boolean on = StardustBoost.enabled && StardustBoost.queue && RenderSystem.getDevice().getBackendName().equals("OpenGL");
		if (on) FENCES.add(RenderSystem.getDevice().createCommandEncoder().createFence());
		while (FENCES.size() > (on ? AHEAD : 0)) {
			try (GpuFence fence = FENCES.poll()) {
				fence.awaitCompletion(Long.MAX_VALUE);
			}
		}
	}
}
