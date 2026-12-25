package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.vulkan.KHRSurface.*;
import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.VK13.*;

import br.com.teamstardust.boost.StardustBoost;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandBufferSubmitInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkImageBlit;
import org.lwjgl.vulkan.VkImageMemoryBarrier2;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;
import org.lwjgl.vulkan.VkSemaphoreSubmitInfo;
import org.lwjgl.vulkan.VkSubmitInfo2;
import org.lwjgl.vulkan.VkSurfaceCapabilitiesKHR;
import org.lwjgl.vulkan.VkSurfaceFormatKHR;
import org.lwjgl.vulkan.VkSwapchainCreateInfoKHR;

/** Thread dona da fila da GPU e da swapchain: envia os comandos gravados e apresenta, na ordem recebida. */
final class Presenter {
	/** A imagem a copiar para a tela e o tamanho atual do framebuffer da janela. */
	record Present(long image, int width, int height, int windowWidth, int windowHeight, boolean vsync) {}

	/** {@code value} é o valor timeline sinalizado quando a GPU termina; {@code prologue} e {@code commands} podem ser nulos. */
	record Job(VkCommandBuffer prologue, VkCommandBuffer commands, long value, Present present) {}

	private static final Job STOP = new Job(null, null, 0, null);
	private static final int SLOTS = 3;

	private final VulkanDevice device;
	private final BlockingQueue<Job> queue = new ArrayBlockingQueue<>(8);
	private final Thread thread;
	private volatile Throwable error;

	// daqui para baixo, só a thread de envio
	private final long pool;
	private final VkCommandBuffer[] blits = new VkCommandBuffer[SLOTS];
	private final long[] acquired = new long[SLOTS], slotValue = new long[SLOTS];
	private int slot;
	private long swapchain;
	private long[] images = new long[0], renderDone = new long[0];
	private int extentWidth, extentHeight, requestedWidth, requestedHeight;
	private boolean vsync, stale;
	private Runnable onFirstPresent;

	Presenter(VulkanDevice device, Runnable onFirstPresent) {
		this.device = device;
		this.onFirstPresent = onFirstPresent;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var out = stack.mallocLong(1);
			var info = VkCommandPoolCreateInfo.calloc(stack).sType$Default().flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT).queueFamilyIndex(device.queueFamily);
			Vk.check(vkCreateCommandPool(device.handle, info, null, out), "vkCreateCommandPool");
			pool = out.get(0);
			var allocate = VkCommandBufferAllocateInfo.calloc(stack).sType$Default().commandPool(pool).commandBufferCount(SLOTS);
			var buffers = stack.mallocPointer(SLOTS);
			Vk.check(vkAllocateCommandBuffers(device.handle, allocate, buffers), "vkAllocateCommandBuffers");
			for (int i = 0; i < SLOTS; i++) {
				blits[i] = new VkCommandBuffer(buffers.get(i), device.handle);
				acquired[i] = semaphore();
			}
		}
		thread = new Thread(this::run, "Stardust Vulkan present");
		thread.setDaemon(true);
		thread.start();
	}

	/** Relança na thread principal o que derrubou a de envio. */
	void checkError() {
		if (error != null) throw new IllegalStateException("Falha na thread de envio do Vulkan", error);
	}

	void submit(Job job) {
		try {
			do checkError();
			while (!queue.offer(job, 100, TimeUnit.MILLISECONDS));
		} catch (InterruptedException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Esvazia a fila e encerra a thread; depois disso a fila da GPU pode ser usada por quem chamou. */
	void close() {
		try {
			if (thread.isAlive()) queue.offer(STOP, 5, TimeUnit.SECONDS);
			thread.join(10_000);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		if (thread.isAlive()) {
			StardustBoost.LOGGER.error("Thread de envio do Vulkan não terminou");
			return;
		}
		if (error == null) vkDeviceWaitIdle(device.handle);
		destroySwapchain();
		for (long s : acquired) vkDestroySemaphore(device.handle, s, null);
		vkDestroyCommandPool(device.handle, pool, null);
	}

	private void run() {
		try {
			for (Job job; (job = queue.take()) != STOP; ) process(job);
		} catch (Throwable t) {
			StardustBoost.LOGGER.error("Thread de envio do Vulkan caiu", t);
			error = t;
		}
	}

	private void process(Job job) {
		Present present = job.present;
		if (present == null) {
			submit(job.prologue, job.commands, 0, 0, job.value);
			return;
		}
		// primeiro o quadro, para a GPU trabalhar enquanto a apresentação espera uma imagem
		submit(job.prologue, job.commands, 0, 0, 0);
		if (present.vsync != vsync || present.windowWidth != requestedWidth || present.windowHeight != requestedHeight) stale = true;
		if (stale || swapchain == 0) createSwapchain(present);
		int index = swapchain == 0 ? -1 : acquire();
		if (index < 0) {
			submit(null, null, 0, 0, job.value);
			return;
		}
		VkCommandBuffer blit = record(present, index, job.value);
		submit(null, blit, acquired[slot], renderDone[index], job.value);
		slotValue[slot] = job.value;
		slot = (slot + 1) % SLOTS;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VkPresentInfoKHR.calloc(stack).sType$Default()
				.pWaitSemaphores(stack.longs(renderDone[index]))
				.swapchainCount(1).pSwapchains(stack.longs(swapchain)).pImageIndices(stack.ints(index));
			int result = vkQueuePresentKHR(device.queue, info);
			if (result == VK_ERROR_OUT_OF_DATE_KHR) stale = true;
			else Vk.check(result, "vkQueuePresentKHR");
		}
		if (onFirstPresent != null) {
			onFirstPresent.run();
			onFirstPresent = null;
		}
	}

	/** @return -1 se não há imagem para este quadro (janela escondida ou swapchain velha) */
	private int acquire() {
		// sem limite: o command buffer e o semáforo deste slot não podem ser reusados enquanto em uso
		device.waitFor(slotValue[slot], Long.MAX_VALUE);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var index = stack.mallocInt(1);
			// com limite de tempo: uma janela escondida pode nunca devolver imagem
			int result = vkAcquireNextImageKHR(device.handle, swapchain, 100_000_000L, acquired[slot], 0, index);
			if (result == VK_SUCCESS || result == VK_SUBOPTIMAL_KHR) return index.get(0);
			if (result == VK_ERROR_OUT_OF_DATE_KHR) stale = true;
			else if (result != VK_TIMEOUT && result != VK_NOT_READY) Vk.check(result, "vkAcquireNextImageKHR");
			return -1;
		}
	}

	/** Copia invertendo o eixo y: a linha 0 da textura do jogo é a de baixo da tela. */
	private VkCommandBuffer record(Present present, int index, long value) {
		VkCommandBuffer cmd = blits[slot];
		try (MemoryStack stack = MemoryStack.stackPush()) {
			Vk.check(vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack).sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT)), "vkBeginCommandBuffer");
			GpuProfiler profiler = device.profiler;
			int span = profiler == null ? 0 : profiler.begin(cmd);
			Vk.barrier(cmd);
			transition(cmd, images[index], VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
			int width = Math.min(present.width, extentWidth), height = Math.min(present.height, extentHeight);
			var region = VkImageBlit.calloc(1, stack);
			region.srcSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
			region.dstSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
			region.srcOffsets(1).set(width, height, 1);
			region.dstOffsets(0).set(0, extentHeight, 0);
			region.dstOffsets(1).set(width, extentHeight - height, 1);
			vkCmdBlitImage(cmd, present.image, VK_IMAGE_LAYOUT_GENERAL, images[index], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region, VK_FILTER_NEAREST);
			transition(cmd, images[index], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
			if (profiler != null) profiler.end(cmd, span, "cópia para a tela", value);
			Vk.check(vkEndCommandBuffer(cmd), "vkEndCommandBuffer");
		}
		return cmd;
	}

	private static void transition(VkCommandBuffer cmd, long image, int from, int to) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var barrier = VkImageMemoryBarrier2.calloc(1, stack).sType$Default()
				.srcStageMask(VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT).srcAccessMask(VK_ACCESS_2_TRANSFER_WRITE_BIT)
				.dstStageMask(VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT).dstAccessMask(VK_ACCESS_2_TRANSFER_WRITE_BIT)
				.oldLayout(from).newLayout(to)
				.srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).image(image);
			barrier.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
			vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(barrier));
		}
	}

	private void submit(VkCommandBuffer first, VkCommandBuffer second, long wait, long signalBinary, long value) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var commands = VkCommandBufferSubmitInfo.calloc((first == null ? 0 : 1) + (second == null ? 0 : 1), stack);
			int i = 0;
			if (first != null) commands.get(i++).sType$Default().commandBuffer(first);
			if (second != null) commands.get(i).sType$Default().commandBuffer(second);
			var info = VkSubmitInfo2.calloc(1, stack).sType$Default().pCommandBufferInfos(commands.capacity() == 0 ? null : commands);
			if (wait != 0) {
				info.pWaitSemaphoreInfos(VkSemaphoreSubmitInfo.calloc(1, stack).sType$Default().semaphore(wait).stageMask(VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT));
			}
			int signals = (signalBinary == 0 ? 0 : 1) + (value == 0 ? 0 : 1);
			if (signals > 0) {
				var signal = VkSemaphoreSubmitInfo.calloc(signals, stack);
				int s = 0;
				if (signalBinary != 0) signal.get(s++).sType$Default().semaphore(signalBinary).stageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT);
				if (value != 0) signal.get(s).sType$Default().semaphore(device.timeline).value(value).stageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT);
				info.pSignalSemaphoreInfos(signal);
			}
			Vk.check(vkQueueSubmit2(device.queue, info, 0), "vkQueueSubmit2");
		}
	}

	private void createSwapchain(Present present) {
		vkQueueWaitIdle(device.queue);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var capabilities = VkSurfaceCapabilitiesKHR.calloc(stack);
			Vk.check(vkGetPhysicalDeviceSurfaceCapabilitiesKHR(device.physical, device.surface, capabilities), "surface capabilities");
			int width = capabilities.currentExtent().width(), height = capabilities.currentExtent().height();
			if (width == -1) { // Wayland: quem manda é o framebuffer da janela
				width = Math.clamp(present.windowWidth, capabilities.minImageExtent().width(), capabilities.maxImageExtent().width());
				height = Math.clamp(present.windowHeight, capabilities.minImageExtent().height(), capabilities.maxImageExtent().height());
			}
			vsync = present.vsync;
			requestedWidth = present.windowWidth;
			requestedHeight = present.windowHeight;
			stale = false;
			long old = swapchain;
			if (width == 0 || height == 0) { // minimizada
				destroySwapchain();
				return;
			}
			var count = stack.mallocInt(1);
			vkGetPhysicalDeviceSurfaceFormatsKHR(device.physical, device.surface, count, null);
			var formats = VkSurfaceFormatKHR.calloc(count.get(0), stack);
			vkGetPhysicalDeviceSurfaceFormatsKHR(device.physical, device.surface, count, formats);
			// nunca sRGB, que mudaria as cores
			VkSurfaceFormatKHR format = formats.get(0);
			for (var candidate : formats) {
				if (candidate.format() == VK_FORMAT_B8G8R8A8_UNORM || candidate.format() == VK_FORMAT_R8G8B8A8_UNORM) {
					format = candidate;
					break;
				}
			}
			vkGetPhysicalDeviceSurfacePresentModesKHR(device.physical, device.surface, count, null);
			var modes = stack.mallocInt(count.get(0));
			vkGetPhysicalDeviceSurfacePresentModesKHR(device.physical, device.surface, count, modes);
			int mode = VK_PRESENT_MODE_FIFO_KHR;
			if (!vsync) {
				// o último achado vale: IMMEDIATE tem prioridade sobre MAILBOX
				for (int wanted : new int[]{VK_PRESENT_MODE_MAILBOX_KHR, VK_PRESENT_MODE_IMMEDIATE_KHR}) {
					for (int i = 0; i < modes.capacity(); i++) if (modes.get(i) == wanted) mode = wanted;
				}
			}
			int imageCount = Math.max(3, capabilities.minImageCount() + 1);
			if (capabilities.maxImageCount() > 0) imageCount = Math.min(imageCount, capabilities.maxImageCount());
			var info = VkSwapchainCreateInfoKHR.calloc(stack).sType$Default()
				.surface(device.surface).minImageCount(imageCount).imageFormat(format.format()).imageColorSpace(format.colorSpace())
				.imageArrayLayers(1).imageUsage(VK_IMAGE_USAGE_TRANSFER_DST_BIT).preTransform(capabilities.currentTransform())
				.compositeAlpha(Integer.lowestOneBit(capabilities.supportedCompositeAlpha()))
				.presentMode(mode).clipped(true).oldSwapchain(old);
			info.imageExtent().set(width, height);
			var out = stack.mallocLong(1);
			Vk.check(vkCreateSwapchainKHR(device.handle, info, null, out), "vkCreateSwapchainKHR");
			destroySwapchain();
			swapchain = out.get(0);
			extentWidth = width;
			extentHeight = height;
			vkGetSwapchainImagesKHR(device.handle, swapchain, count, null);
			var handles = stack.mallocLong(count.get(0));
			vkGetSwapchainImagesKHR(device.handle, swapchain, count, handles);
			images = new long[count.get(0)];
			renderDone = new long[images.length];
			handles.get(images);
			for (int i = 0; i < images.length; i++) renderDone[i] = semaphore();
			StardustBoost.LOGGER.info("Swapchain {}x{}, {} imagens, formato {}, modo de apresentação {}", width, height, images.length, format.format(), mode);
		}
	}

	private void destroySwapchain() {
		for (long s : renderDone) vkDestroySemaphore(device.handle, s, null);
		renderDone = new long[0];
		if (swapchain != 0) vkDestroySwapchainKHR(device.handle, swapchain, null);
		swapchain = 0;
	}

	private long semaphore() {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var out = stack.mallocLong(1);
			Vk.check(vkCreateSemaphore(device.handle, VkSemaphoreCreateInfo.calloc(stack).sType$Default(), null, out), "vkCreateSemaphore");
			return out.get(0);
		}
	}
}
