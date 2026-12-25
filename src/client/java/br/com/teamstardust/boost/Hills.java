package br.com.teamstardust.boost;

import br.com.teamstardust.boost.pack.Shaders;
import br.com.teamstardust.boost.vulkan.VulkanHills;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.GpuFence;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.system.MemoryUtil;

/**
 * Corte do terreno atrás de outro terreno, todo na GPU e no mesmo quadro: desenha as seções visíveis no quadro
 * anterior, testa as caixas de todas contra essa profundidade e desenha as que apareceram. O que não passa no
 * teste está coberto por geometria deste quadro, então um histórico velho só custa tempo, nunca some nada.
 */
public final class Hills {
	/** Compute e caixas em cada backend. */
	public interface Backend {
		void cull(int phase);
	}

	private static final int BOX_BYTES = 48, STATS_BYTES = 16, PROBE_FRAMES = 60, READBACKS = 3;
	/** Folga para o plano próximo e o balanço: com a câmera a menos disso da caixa, a seção é sempre visível. */
	private static final double NEAR = 2;
	private static final int USAGE = 8 | 16 | 32; // COPY_DST | COPY_SRC | VERTEX
	/** {@code always}: nunca desliga sozinho, para conferir a imagem e calibrar. */
	private static final boolean ALWAYS = "always".equals(System.getProperty("stardust.hills"));

	/** Para o benchmark. */
	static long culledFrames, samples, hiddenCommands, hiddenQuads;

	private static Backend backend;
	private static boolean unsupported;
	private static final HillsSwitch auto = new HillsSwitch();
	private static ByteBuffer scratch = MemoryUtil.memAlloc(1 << 16);
	private static GpuBuffer boxes, visible, stats;
	private static final GpuBuffer[] readback = new GpuBuffer[READBACKS];
	private static final GpuFence[] fences = new GpuFence[READBACKS];
	private static GpuBufferSlice sectionUniform;
	private static int skipped, frame = 1, sections, opaque, total, maxSlot;
	private static boolean active, probe;

	private Hills() {}

	static boolean on() {
		return ALWAYS || auto.on();
	}

	/** Decide se este quadro testa a visibilidade. */
	static boolean begin(int count) {
		active = false;
		// shortcut: o corte dos morros não sabe o que o programa do pacote desloca ou descarta; fica desligado com ele
		if (!StardustBoost.hills || Shaders.active() || !supported()) return false;
		poll();
		probe = !ALWAYS && !auto.on();
		if (probe && ++skipped < PROBE_FRAMES) return false;
		skipped = 0;
		maxSlot = 0;
		if (scratch.capacity() < count * BOX_BYTES) scratch = MemoryUtil.memRealloc(scratch, Mth.smallestEncompassingPowerOfTwo(count * BOX_BYTES));
		scratch.clear();
		return true;
	}

	/** Uma por seção enviada, na ordem do baseInstance dos comandos. */
	static void section(int slot, int x, int y, int z, float[] bounds, Vec3 camera) {
		if (bounds == null || near(bounds, camera.x - x, camera.y - y, camera.z - z)) slot = -1;
		else maxSlot = Math.max(maxSlot, slot);
		scratch.putInt(x).putInt(y).putInt(z).putInt(slot);
		for (int i = 0; i < 6; i++) {
			scratch.putFloat(bounds == null ? 0 : bounds[i]);
			if (i % 3 == 2) scratch.putFloat(0);
		}
	}

	static boolean near(float[] b, double x, double y, double z) {
		return x > b[0] - NEAR && y > b[1] - NEAR && z > b[2] - NEAR && x < b[3] + NEAR && y < b[4] + NEAR && z < b[5] + NEAR;
	}

	static void upload(CommandEncoder encoder, GpuBufferSlice uniform, int opaqueCommands, int commands) {
		sectionUniform = uniform;
		opaque = opaqueCommands;
		total = commands;
		sections = scratch.position() / BOX_BYTES;
		if (sections == 0 || opaque == 0) return;
		scratch.flip();
		if (boxes == null || boxes.size() < scratch.remaining()) {
			if (boxes != null) boxes.close();
			boxes = create("Stardust boxes", USAGE, scratch.capacity());
		}
		encoder.writeToBuffer(boxes.slice(0, scratch.remaining()), scratch);
		int slots = Mth.smallestEncompassingPowerOfTwo(Math.max(maxSlot + 1, 4096));
		if (visible == null || visible.size() < slots * 4L) {
			if (visible != null) visible.close();
			ByteBuffer zeros = MemoryUtil.memCalloc(slots * 4);
			visible = RenderSystem.getDevice().createBuffer(() -> "Stardust visible", USAGE, zeros);
			MemoryUtil.memFree(zeros);
		}
		if (stats == null) stats = create("Stardust hills stats", USAGE, STATS_BYTES);
		ByteBuffer zero = MemoryUtil.memCalloc(STATS_BYTES);
		encoder.writeToBuffer(stats.slice(), zero);
		MemoryUtil.memFree(zero);
		frame++;
		active = true;
	}

	static boolean active() {
		return active;
	}

	/** Antes do primeiro passe: liga o que era visível. Medindo, desenha tudo, e o resultado é o mesmo. */
	static void first() {
		backend.cull(probe ? 1 : 0);
	}

	/** Entre os passes: liga o que passou no teste e ainda não foi desenhado. */
	static void last() {
		backend.cull(2);
		culledFrames++;
		for (int i = 0; i < READBACKS; i++) {
			if (fences[i] != null) continue;
			if (readback[i] == null) readback[i] = create("Stardust hills readback", 1 | 8, STATS_BYTES); // MAP_READ | COPY_DST
			var encoder = RenderSystem.getDevice().createCommandEncoder();
			encoder.copyToBuffer(stats.slice(), readback[i].slice());
			fences[i] = encoder.createFence();
			break;
		}
	}

	/** Lê, com alguns quadros de atraso e sem esperar, quanto o corte escondeu. */
	private static void poll() {
		for (int i = 0; i < READBACKS; i++) {
			if (fences[i] == null || !fences[i].awaitCompletion(0)) continue;
			fences[i].close();
			fences[i] = null;
			try (var view = RenderSystem.getDevice().createCommandEncoder().mapBuffer(readback[i], true, false)) {
				long commands = view.data().getInt(0), quads = view.data().getInt(4) / 6;
				auto.sample(quads);
				samples++;
				hiddenCommands += commands;
				hiddenQuads += quads;
			}
		}
	}

	static void glBoxes() {
		((GlHills) backend).boxes();
	}

	private static GpuBuffer create(String label, int usage, long size) {
		return RenderSystem.getDevice().createBuffer(() -> label, usage, size);
	}

	private static boolean supported() {
		if (backend == null && !unsupported) {
			try {
				backend = RenderSystem.getDevice().getBackendName().equals("Vulkan") ? VulkanHills.current() : GlHills.create();
			} catch (RuntimeException e) {
				StardustBoost.LOGGER.warn("Falha ao preparar o corte atrás dos morros", e);
			}
			unsupported = backend == null;
			if (unsupported) StardustBoost.LOGGER.info("Corte atrás dos morros indisponível nesta GPU.");
		}
		return backend != null;
	}

	public static String source(String name) {
		return resource("common.glsl") + resource(name);
	}

	private static String resource(String name) {
		try (InputStream in = Hills.class.getResourceAsStream("/stardust-boost/hills/" + name)) {
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	public static GpuBuffer boxes() {
		return boxes;
	}

	public static GpuBuffer visible() {
		return visible;
	}

	public static GpuBuffer stats() {
		return stats;
	}

	public static GpuBufferSlice sectionUniform() {
		return sectionUniform;
	}

	public static int frame() {
		return frame;
	}

	public static int sections() {
		return sections;
	}

	public static int opaqueCommands() {
		return opaque;
	}

	public static int commands() {
		return total;
	}
}
