package br.com.teamstardust.boost;

import com.mojang.blaze3d.GraphicsWorkarounds;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuFence;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;
import org.lwjgl.system.MemoryUtil;

/**
 * Envios grandes do modo imediato vão para buffers mapeados de forma persistente, um por envio, em vez de
 * bufferSubData num buffer só, que faz o driver copiar e sincronizar.
 */
public final class ImmediateUploads {
	private static final int FRAMES = 3, MIN_BYTES = 32 * 1024, IDLE_FRAMES = 600;

	private static final class Entry {
		GpuBuffer buffer;
		long lastUsed;
	}

	@SuppressWarnings("unchecked")
	private static final List<Entry>[] SLOTS = new List[] {new ArrayList<>(), new ArrayList<>(), new ArrayList<>()};
	private static final GpuFence[] FENCES = new GpuFence[FRAMES];
	private static GpuDevice checked;
	private static boolean supported, inFrame;
	private static int slot, used;
	private static long frame;

	private ImmediateUploads() {}

	public static void beginFrame() {
		inFrame = true;
	}

	/** Depois de todos os desenhos do quadro. */
	public static void endFrame() {
		inFrame = false;
		frame++;
		if (used == 0) return;
		var entries = SLOTS[slot];
		while (entries.size() > used && frame - entries.getLast().lastUsed > IDLE_FRAMES) entries.removeLast().buffer.close();
		FENCES[slot] = RenderSystem.getDevice().createCommandEncoder().createFence();
		slot = (slot + 1) % FRAMES;
		used = 0;
	}

	/** @return o buffer com os dados a partir do byte 0, ou null para o envio seguir o jogo */
	public static @Nullable GpuBuffer upload(ByteBuffer data) {
		int length = data.remaining();
		if (!StardustBoost.enabled || !StardustBoost.uploads || length < MIN_BYTES || !RenderSystem.isOnRenderThread() || !inFrame) return null;
		GpuDevice device = RenderSystem.getDevice();
		if (device != checked) {
			checked = device;
			// sem ARB_buffer_storage, mapear custa chamadas GL a cada envio
			supported = device.getBackendName().equals("OpenGL") && device.getEnabledExtensions().contains("GL_ARB_buffer_storage")
				&& !GraphicsWorkarounds.get(device).alwaysCreateFreshImmediateBuffer();
		}
		if (!supported) return null;
		if (FENCES[slot] != null) { // a placa ainda pode estar lendo os buffers de três quadros atrás
			FENCES[slot].awaitCompletion(Long.MAX_VALUE);
			FENCES[slot].close();
			FENCES[slot] = null;
		}
		var entries = SLOTS[slot];
		if (used == entries.size()) entries.add(new Entry());
		Entry entry = entries.get(used++);
		entry.lastUsed = frame;
		if (entry.buffer == null || entry.buffer.size() < length) {
			if (entry.buffer != null) entry.buffer.close();
			entry.buffer = device.createBuffer(() -> "Stardust immediate vertices", GpuBuffer.USAGE_MAP_WRITE | GpuBuffer.USAGE_VERTEX,
				Mth.smallestEncompassingPowerOfTwo(length));
		}
		// no buffer persistente mapear é só fatiar; fechar faz o flush que a memória não coerente exige
		try (var view = device.createCommandEncoder().mapBuffer(entry.buffer.slice(0, length), false, true)) {
			MemoryUtil.memCopy(data, view.data());
		}
		return entry.buffer;
	}
}
