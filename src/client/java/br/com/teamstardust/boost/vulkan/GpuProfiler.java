package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.vulkan.VK13.*;

import br.com.teamstardust.boost.StardustBoost;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;

/**
 * Tempo de GPU por passe, ligado por {@code -Dstardust.gpuprofile=true}; registra a média a cada 5 s.
 * Passes vizinhos se sobrepõem na GPU, então os valores são aproximados. Usada pela thread principal e pela de envio.
 */
final class GpuProfiler {
	private static final int PAIRS = 4096;
	private final VulkanDevice device;
	private final long pool;
	private final ArrayDeque<Span> pending = new ArrayDeque<>();
	private final Map<String, double[]> totals = new HashMap<>();
	private int next, frames;
	private long since = System.nanoTime();

	private record Span(String label, int pair, long value) {}

	GpuProfiler(VulkanDevice device) {
		this.device = device;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VkQueryPoolCreateInfo.calloc(stack).sType$Default().queryType(VK_QUERY_TYPE_TIMESTAMP).queryCount(PAIRS * 2);
			var out = stack.mallocLong(1);
			Vk.check(vkCreateQueryPool(device.handle, info, null, out), "vkCreateQueryPool");
			pool = out.get(0);
		}
	}

	/** Fora de um passe de renderização. */
	synchronized int begin(VkCommandBuffer cmd) {
		int pair = next++ % PAIRS;
		vkCmdResetQueryPool(cmd, pool, pair * 2, 2);
		vkCmdWriteTimestamp2(cmd, VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, pool, pair * 2);
		return pair;
	}

	synchronized void end(VkCommandBuffer cmd, int pair, String label, long value) {
		vkCmdWriteTimestamp2(cmd, VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, pool, pair * 2 + 1);
		pending.add(new Span(label, pair, value));
	}

	synchronized void frame(long completed) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var out = stack.mallocLong(2);
			for (Span span; (span = pending.peekFirst()) != null && span.value <= completed; pending.removeFirst()) {
				if (vkGetQueryPoolResults(device.handle, pool, span.pair * 2, 2, out, 8, VK_QUERY_RESULT_64_BIT) == VK_SUCCESS) {
					totals.computeIfAbsent(span.label, l -> new double[1])[0] += (out.get(1) - out.get(0)) * (double) device.timestampPeriod;
				}
			}
		}
		frames++;
		if (System.nanoTime() - since < 5_000_000_000L) return;
		double total = totals.values().stream().mapToDouble(v -> v[0]).sum();
		StardustBoost.LOGGER.info("GPU: {} quadros, {} us por quadro somando os passes", frames, String.format(Locale.ROOT, "%.0f", total / frames / 1000));
		totals.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0])).limit(25)
			.forEach(e -> StardustBoost.LOGGER.info("GPU:   {} us  {}", String.format(Locale.ROOT, "%7.1f", e.getValue()[0] / frames / 1000), e.getKey()));
		totals.clear();
		frames = 0;
		since = System.nanoTime();
	}

	void destroy() {
		vkDestroyQueryPool(device.handle, pool, null);
	}
}
