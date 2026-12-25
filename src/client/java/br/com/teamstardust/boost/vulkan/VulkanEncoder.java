package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.util.vma.Vma.*;
import static org.lwjgl.vulkan.VK13.*;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.buffers.GpuFence;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.systems.GpuQuery;
import com.mojang.blaze3d.systems.RenderPassBackend;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.function.Supplier;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkClearAttachment;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkClearDepthStencilValue;
import org.lwjgl.vulkan.VkClearRect;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkImageCopy;
import org.lwjgl.vulkan.VkImageMemoryBarrier2;
import org.lwjgl.vulkan.VkImageSubresourceRange;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkQueryPoolCreateInfo;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkRenderingAttachmentInfo;
import org.lwjgl.vulkan.VkRenderingInfo;
import org.lwjgl.vulkan.VkViewport;

/**
 * Grava os comandos da thread principal. Cada envio tem dois buffers: o de preparo, para o que pode ser antecipado
 * (recursos recém-criados), e o principal. O semáforo timeline do dispositivo diz até onde a GPU chegou.
 */
final class VulkanEncoder implements CommandEncoderBackend {
	private static final int STAGING_CHUNK = 8 << 20;
	private static final int QUERIES = 64;
	private static final int FRAMES_IN_FLIGHT = 2;

	private final VulkanDevice device;
	private final long pool, queries;
	private final ArrayDeque<VkCommandBuffer> freeCommands = new ArrayDeque<>();
	private final ArrayDeque<Retired<VkCommandBuffer>> usedCommands = new ArrayDeque<>();
	private final ArrayDeque<Retired<Runnable>> garbage = new ArrayDeque<>();
	private final ArrayDeque<Retired<Staging>> usedStaging = new ArrayDeque<>();
	private final ArrayDeque<Staging> freeStaging = new ArrayDeque<>();
	private final long[] frames = new long[FRAMES_IN_FLIGHT];
	private int frame, query;
	private Staging staging;
	private VkCommandBuffer prologue, commands;
	/** Valor timeline que o envio em gravação vai sinalizar. */
	private long next = 1;
	private VulkanRenderPass pass;
	private VulkanTexture presented;

	private record Retired<T>(long value, T item) {}

	private static final class Staging {
		long buffer, allocation, address, size, used;
	}

	VulkanEncoder(VulkanDevice device) {
		this.device = device;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var out = stack.mallocLong(1);
			var info = VkCommandPoolCreateInfo.calloc(stack).sType$Default().flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT).queueFamilyIndex(device.queueFamily);
			Vk.check(vkCreateCommandPool(device.handle, info, null, out), "vkCreateCommandPool");
			pool = out.get(0);
			var queryInfo = VkQueryPoolCreateInfo.calloc(stack).sType$Default().queryType(VK_QUERY_TYPE_TIMESTAMP).queryCount(QUERIES * 2);
			Vk.check(vkCreateQueryPool(device.handle, queryInfo, null, out), "vkCreateQueryPool");
			queries = out.get(0);
		}
	}

	// ---- gravação e envio ----

	private VkCommandBuffer begin() {
		VkCommandBuffer cmd = freeCommands.pollFirst();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			if (cmd == null) {
				var out = stack.mallocPointer(1);
				var info = VkCommandBufferAllocateInfo.calloc(stack).sType$Default().commandPool(pool).commandBufferCount(1);
				Vk.check(vkAllocateCommandBuffers(device.handle, info, out), "vkAllocateCommandBuffers");
				cmd = new VkCommandBuffer(out.get(0), device.handle);
			}
			Vk.check(vkBeginCommandBuffer(cmd, VkCommandBufferBeginInfo.calloc(stack).sType$Default().flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT)), "vkBeginCommandBuffer");
		}
		return cmd;
	}

	VkCommandBuffer commands() {
		if (commands == null) commands = begin();
		return commands;
	}

	private VkCommandBuffer prologue() {
		if (prologue == null) prologue = begin();
		return prologue;
	}

	long pendingValue() {
		return next;
	}

	private void end(VkCommandBuffer cmd) {
		if (cmd == null) return;
		// o que a CPU vai ler depois da fence
		Vk.barrier(cmd, VK_PIPELINE_STAGE_2_HOST_BIT | VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT,
			VK_ACCESS_2_HOST_READ_BIT | VK_ACCESS_2_MEMORY_READ_BIT | VK_ACCESS_2_MEMORY_WRITE_BIT);
		Vk.check(vkEndCommandBuffer(cmd), "vkEndCommandBuffer");
		usedCommands.add(new Retired<>(next, cmd));
	}

	/** Entrega o que foi gravado à thread de envio. @return o valor timeline que cobre tudo até aqui */
	long flush(Presenter.Present present) {
		if (prologue == null && commands == null && present == null) return next - 1;
		if (pass != null) throw new IllegalStateException("Envio no meio de um passe");
		end(prologue);
		end(commands);
		long value = next++;
		device.presenter.submit(new Presenter.Job(prologue, commands, value, present));
		prologue = commands = null;
		return value;
	}

	void presentFrame(long window) {
		Presenter.Present present = null;
		if (presented != null && !presented.isClosed()) {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				var width = stack.mallocInt(1);
				var height = stack.mallocInt(1);
				org.lwjgl.glfw.GLFW.glfwGetFramebufferSize(window, width, height);
				if (width.get(0) > 0 && height.get(0) > 0) {
					present = new Presenter.Present(presented.image, presented.getWidth(0), presented.getHeight(0), width.get(0), height.get(0), device.vsync);
				}
			}
		}
		presented = null;
		device.presenter.checkError();
		// no máximo FRAMES_IN_FLIGHT quadros entre a CPU e a GPU, para não atrasar os comandos do jogador
		device.waitFor(frames[frame], Long.MAX_VALUE);
		// força um envio mesmo sem nada gravado, para o quadro ter um valor próprio
		commands();
		frames[frame] = flush(present);
		frame = (frame + 1) % FRAMES_IN_FLIGHT;
		collect();
	}

	private void collect() {
		long completed = device.completed();
		while (!usedCommands.isEmpty() && usedCommands.peekFirst().value <= completed) freeCommands.add(usedCommands.pollFirst().item);
		while (!garbage.isEmpty() && garbage.peekFirst().value <= completed) garbage.pollFirst().item.run();
		while (!usedStaging.isEmpty() && usedStaging.peekFirst().value <= completed) freeStaging.add(usedStaging.pollFirst().item);
		if (device.profiler != null) device.profiler.frame(completed);
	}

	/** Recurso fechado: só é liberado depois que a GPU passar do envio que ainda pode usá-lo. */
	void defer(Runnable destroy) {
		garbage.add(new Retired<>(next, destroy));
	}

	// ---- área de preparo ----

	private Staging stagingBuffer(long size) {
		Staging s = new Staging();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VkBufferCreateInfo.calloc(stack).sType$Default().size(size).usage(VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
			var allocation = VmaAllocationCreateInfo.calloc(stack).usage(VMA_MEMORY_USAGE_AUTO_PREFER_HOST)
				.flags(VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT | VMA_ALLOCATION_CREATE_MAPPED_BIT)
				.requiredFlags(VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
			var buffer = stack.mallocLong(1);
			var pointer = stack.mallocPointer(1);
			var result = VmaAllocationInfo.calloc(stack);
			Vk.check(vmaCreateBuffer(device.allocator, info, allocation, buffer, pointer, result), "staging");
			s.buffer = buffer.get(0);
			s.allocation = pointer.get(0);
			s.address = result.pMappedData();
			s.size = size;
		}
		return s;
	}

	/** @return o bloco com pelo menos {@code size} bytes livres em {@code used} */
	private Staging reserve(long size) {
		if (size > STAGING_CHUNK) {
			Staging own = stagingBuffer(size);
			defer(() -> vmaDestroyBuffer(device.allocator, own.buffer, own.allocation));
			return own;
		}
		if (staging != null && staging.used + size > staging.size) {
			usedStaging.add(new Retired<>(next, staging));
			staging = null;
		}
		if (staging == null) {
			staging = freeStaging.pollFirst();
			if (staging == null) staging = stagingBuffer(STAGING_CHUNK);
			staging.used = 0;
		}
		return staging;
	}

	private static void advance(Staging s, long size) {
		s.used = (s.used + size + 15) & ~15L; // alinhado para qualquer formato de texel
	}

	/** Copia {@code length} bytes para o buffer; no de preparo, se ele acabou de ser criado. */
	void upload(long address, long length, VulkanBuffer target, long offset, boolean fresh) {
		if (length == 0) return;
		Staging s = reserve(length);
		MemoryUtil.memCopy(address, s.address + s.used, length);
		VkCommandBuffer cmd = fresh ? prologue() : commands();
		if (!fresh) Vk.barrier(cmd);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			vkCmdCopyBuffer(cmd, s.buffer, target.handle, VkBufferCopy.calloc(1, stack).srcOffset(s.used).dstOffset(offset).size(length));
		}
		advance(s, length);
	}

	/** Imagem nova: vai para GENERAL e zerada, como o driver de OpenGL costuma entregar. */
	void initialize(VulkanTexture texture) {
		VkCommandBuffer cmd = prologue();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var barrier = VkImageMemoryBarrier2.calloc(1, stack).sType$Default()
				.srcStageMask(VK_PIPELINE_STAGE_2_NONE)
				.dstStageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT).dstAccessMask(VK_ACCESS_2_MEMORY_READ_BIT | VK_ACCESS_2_MEMORY_WRITE_BIT)
				.oldLayout(VK_IMAGE_LAYOUT_UNDEFINED).newLayout(VK_IMAGE_LAYOUT_GENERAL)
				.srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).image(texture.image);
			var range = VkImageSubresourceRange.calloc(stack).aspectMask(texture.aspect()).levelCount(VK_REMAINING_MIP_LEVELS).layerCount(VK_REMAINING_ARRAY_LAYERS);
			barrier.subresourceRange(range);
			vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pImageMemoryBarriers(barrier));
			if (texture.getFormat().hasDepthAspect()) {
				vkCmdClearDepthStencilImage(cmd, texture.image, VK_IMAGE_LAYOUT_GENERAL, VkClearDepthStencilValue.calloc(stack), range);
			} else {
				vkCmdClearColorImage(cmd, texture.image, VK_IMAGE_LAYOUT_GENERAL, VkClearColorValue.calloc(stack), range);
			}
		}
	}

	// ---- passes ----

	@Override
	public RenderPassBackend createRenderPass(Supplier<String> label, GpuTextureView colorTexture, OptionalInt clearColor) {
		return createRenderPass(label, colorTexture, clearColor, null, OptionalDouble.empty());
	}

	@Override
	public RenderPassBackend createRenderPass(Supplier<String> label, GpuTextureView colorTexture, OptionalInt clearColor,
			GpuTextureView depthTexture, OptionalDouble clearDepth) {
		return renderPass(label, new VulkanTexture[] {(VulkanTexture) colorTexture.texture()}, colorTexture, depthTexture, clearColor, clearDepth);
	}

	/** Vários alvos, sem limpar: os passes de shader pack. */
	VulkanRenderPass createRenderPass(String label, GpuTextureView[] colorViews, GpuTextureView depthTexture) {
		VulkanTexture[] colors = new VulkanTexture[colorViews.length];
		for (int i = 0; i < colors.length; i++) colors[i] = (VulkanTexture) colorViews[i].texture();
		return renderPass(() -> label, colors, colorViews[0], depthTexture, OptionalInt.empty(), OptionalDouble.empty());
	}

	private VulkanRenderPass renderPass(Supplier<String> label, VulkanTexture[] colors, GpuTextureView colorTexture, GpuTextureView depthTexture,
			OptionalInt clearColor, OptionalDouble clearDepth) {
		VulkanTexture depth = depthTexture == null ? null : (VulkanTexture) depthTexture.texture();
		VkCommandBuffer cmd = commands();
		Vk.barrier(cmd);
		int span = 0;
		if (device.profiler != null) span = device.profiler.begin(cmd);
		int width = colorTexture.getWidth(0), height = colorTexture.getHeight(0);
		beginRendering(cmd, colors, depth, colorTexture.baseMipLevel(), width, height, clearColor, clearDepth);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			vkCmdSetViewport(cmd, 0, VkViewport.calloc(1, stack).width(width).height(height).maxDepth(1));
		}
		pass = new VulkanRenderPass(device, this, cmd, colors, depth, width, height);
		if (device.profiler != null) {
			pass.span = span;
			pass.label = label.get();
		}
		return pass;
	}

	private static void beginRendering(VkCommandBuffer cmd, VulkanTexture[] colors, VulkanTexture depth, int mip, int width, int height,
			OptionalInt clearColor, OptionalDouble clearDepth) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VkRenderingInfo.calloc(stack).sType$Default().layerCount(1);
			info.renderArea().extent().set(width, height);
			if (colors != null) {
				var attachment = VkRenderingAttachmentInfo.calloc(colors.length, stack);
				for (int i = 0; i < colors.length; i++) {
					var one = attachment.get(i).sType$Default().imageView(colors[i].attachment(mip)).imageLayout(VK_IMAGE_LAYOUT_GENERAL)
						.loadOp(clearColor.isPresent() ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD).storeOp(VK_ATTACHMENT_STORE_OP_STORE);
					clearColor.ifPresent(argb -> color(one.clearValue().color(), argb));
				}
				info.pColorAttachments(attachment);
			}
			if (depth != null) {
				var attachment = VkRenderingAttachmentInfo.calloc(stack).sType$Default()
					.imageView(depth.attachment(mip)).imageLayout(VK_IMAGE_LAYOUT_GENERAL)
					.loadOp(clearDepth.isPresent() ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD).storeOp(VK_ATTACHMENT_STORE_OP_STORE);
				attachment.clearValue().depthStencil().depth((float) clearDepth.orElse(1));
				info.pDepthAttachment(attachment);
			}
			vkCmdBeginRendering(cmd, info);
		}
	}

	private static void color(VkClearColorValue value, int argb) {
		value.float32(0, (argb >> 16 & 255) / 255f).float32(1, (argb >> 8 & 255) / 255f).float32(2, (argb & 255) / 255f).float32(3, (argb >>> 24) / 255f);
	}

	void finishRenderPass(VulkanRenderPass finished) {
		vkCmdEndRendering(finished.cmd);
		if (device.profiler != null) device.profiler.end(finished.cmd, finished.span, finished.label, next);
		pass = null;
	}

	@Override
	public boolean isInRenderPass() {
		return pass != null;
	}

	// ---- limpezas: um passe vazio com loadOp=CLEAR, que mantém a compressão de profundidade ----
	// shortcut: não junta a limpeza ao passe seguinte; juntar se a GPU for o gargalo

	private void clear(GpuTexture color, OptionalInt argb, GpuTexture depth, OptionalDouble depthValue) {
		VkCommandBuffer cmd = commands();
		Vk.barrier(cmd);
		GpuTexture size = color != null ? color : depth;
		int span = device.profiler == null ? 0 : device.profiler.begin(cmd);
		beginRendering(cmd, color == null ? null : new VulkanTexture[] {(VulkanTexture) color}, (VulkanTexture) depth, 0, size.getWidth(0), size.getHeight(0), argb, depthValue);
		vkCmdEndRendering(cmd);
		if (device.profiler != null) device.profiler.end(cmd, span, "limpeza", next);
	}

	@Override
	public void clearColorTexture(GpuTexture colorTexture, int clearColor) {
		clear(colorTexture, OptionalInt.of(clearColor), null, OptionalDouble.empty());
	}

	@Override
	public void clearColorAndDepthTextures(GpuTexture colorTexture, int clearColor, GpuTexture depthTexture, double clearDepth) {
		clear(colorTexture, OptionalInt.of(clearColor), depthTexture, OptionalDouble.of(clearDepth));
	}

	@Override
	public void clearColorAndDepthTextures(GpuTexture colorTexture, int clearColor, GpuTexture depthTexture, double clearDepth,
			int regionX, int regionY, int regionWidth, int regionHeight) {
		VkCommandBuffer cmd = commands();
		Vk.barrier(cmd);
		beginRendering(cmd, new VulkanTexture[] {(VulkanTexture) colorTexture}, (VulkanTexture) depthTexture, 0, colorTexture.getWidth(0), colorTexture.getHeight(0),
			OptionalInt.empty(), OptionalDouble.empty());
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var attachments = VkClearAttachment.calloc(2, stack);
			attachments.get(0).aspectMask(VK_IMAGE_ASPECT_COLOR_BIT);
			color(attachments.get(0).clearValue().color(), clearColor);
			attachments.get(1).aspectMask(VK_IMAGE_ASPECT_DEPTH_BIT).clearValue().depthStencil().depth((float) clearDepth);
			var rect = VkClearRect.calloc(1, stack).layerCount(1);
			rect.rect().offset().set(regionX, regionY);
			rect.rect().extent().set(regionWidth, regionHeight);
			vkCmdClearAttachments(cmd, attachments, rect);
		}
		vkCmdEndRendering(cmd);
	}

	@Override
	public void clearDepthTexture(GpuTexture depthTexture, double clearDepth) {
		clear(null, OptionalInt.empty(), depthTexture, OptionalDouble.of(clearDepth));
	}

	// ---- cópias ----

	@Override
	public void writeToBuffer(GpuBufferSlice destination, ByteBuffer data) {
		VulkanBuffer buffer = (VulkanBuffer) destination.buffer();
		if (buffer.isClosed()) throw new IllegalStateException("Buffer already closed");
		if ((buffer.usage() & GpuBuffer.USAGE_COPY_DST) == 0) throw new IllegalStateException("Buffer needs USAGE_COPY_DST to be a destination for a copy");
		if (data.remaining() > destination.length() || destination.offset() + destination.length() > buffer.size()) {
			throw new IllegalArgumentException("Cannot write more data than the slice allows");
		}
		upload(MemoryUtil.memAddress(data), data.remaining(), buffer, destination.offset(), false);
	}

	@Override
	public GpuBuffer.MappedView mapBuffer(GpuBufferSlice slice, boolean read, boolean write) {
		return ((VulkanBuffer) slice.buffer()).map(slice.offset(), slice.length(), read, write);
	}

	@Override
	public void copyToBuffer(GpuBufferSlice source, GpuBufferSlice target) {
		VkCommandBuffer cmd = commands();
		Vk.barrier(cmd);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			vkCmdCopyBuffer(cmd, ((VulkanBuffer) source.buffer()).handle, ((VulkanBuffer) target.buffer()).handle,
				VkBufferCopy.calloc(1, stack).srcOffset(source.offset()).dstOffset(target.offset()).size(source.length()));
		}
	}

	@Override
	public void writeToTexture(GpuTexture destination, NativeImage source, int mipLevel, int depthOrLayer, int destX, int destY,
			int width, int height, int sourceX, int sourceY) {
		write((VulkanTexture) destination, source.getPointer(), source.getWidth(), sourceX, sourceY, source.format(), mipLevel, depthOrLayer, destX, destY, width, height);
	}

	@Override
	public void writeToTexture(GpuTexture destination, ByteBuffer source, NativeImage.Format format, int mipLevel, int depthOrLayer,
			int destX, int destY, int width, int height) {
		write((VulkanTexture) destination, MemoryUtil.memAddress(source), width, 0, 0, format, mipLevel, depthOrLayer, destX, destY, width, height);
	}

	private void write(VulkanTexture texture, long pixels, int rowPixels, int sourceX, int sourceY, NativeImage.Format format,
			int mipLevel, int layer, int destX, int destY, int width, int height) {
		if (width <= 0 || height <= 0) return;
		int from = format.components(), to = texture.getFormat().pixelSize();
		long size = (long) width * height * to;
		Staging s = reserve(size);
		long out = s.address + s.used;
		for (int y = 0; y < height; y++) {
			long row = pixels + ((long) (sourceY + y) * rowPixels + sourceX) * from;
			if (from == to) {
				MemoryUtil.memCopy(row, out + (long) y * width * to, (long) width * to);
				continue;
			}
			// como o OpenGL: componentes ausentes viram 0, e o alfa, 1
			for (int x = 0; x < width; x++) {
				for (int c = 0; c < to; c++) {
					byte value = c < from ? MemoryUtil.memGetByte(row + (long) x * from + c) : (byte) (c == 3 ? 255 : 0);
					MemoryUtil.memPutByte(out + ((long) y * width + x) * to + c, value);
				}
			}
		}
		VkCommandBuffer cmd = commands();
		Vk.barrier(cmd);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var region = VkBufferImageCopy.calloc(1, stack).bufferOffset(s.used);
			region.imageSubresource().aspectMask(texture.aspect()).mipLevel(mipLevel).baseArrayLayer(layer).layerCount(1);
			region.imageOffset().set(destX, destY, 0);
			region.imageExtent().set(width, height, 1);
			vkCmdCopyBufferToImage(cmd, s.buffer, texture.image, VK_IMAGE_LAYOUT_GENERAL, region);
		}
		advance(s, size);
	}

	@Override
	public void copyTextureToBuffer(GpuTexture source, GpuBuffer destination, long offset, Runnable callback, int mipLevel) {
		copyTextureToBuffer(source, destination, offset, callback, mipLevel, 0, 0, source.getWidth(mipLevel), source.getHeight(mipLevel));
	}

	@Override
	public void copyTextureToBuffer(GpuTexture source, GpuBuffer destination, long offset, Runnable callback, int mipLevel,
			int x, int y, int width, int height) {
		VulkanTexture texture = (VulkanTexture) source;
		VkCommandBuffer cmd = commands();
		Vk.barrier(cmd);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var region = VkBufferImageCopy.calloc(1, stack).bufferOffset(offset);
			region.imageSubresource().aspectMask(texture.aspect()).mipLevel(mipLevel).layerCount(1);
			region.imageOffset().set(x, y, 0);
			region.imageExtent().set(width, height, 1);
			vkCmdCopyImageToBuffer(cmd, texture.image, VK_IMAGE_LAYOUT_GENERAL, ((VulkanBuffer) destination).handle, region);
		}
		RenderSystem.queueFencedTask(callback);
	}

	@Override
	public void copyTextureToTexture(GpuTexture source, GpuTexture destination, int mipLevel, int destX, int destY,
			int sourceX, int sourceY, int width, int height) {
		VulkanTexture from = (VulkanTexture) source, to = (VulkanTexture) destination;
		VkCommandBuffer cmd = commands();
		Vk.barrier(cmd);
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var region = VkImageCopy.calloc(1, stack);
			region.srcSubresource().aspectMask(from.aspect()).mipLevel(mipLevel).layerCount(1);
			region.dstSubresource().aspectMask(to.aspect()).mipLevel(mipLevel).layerCount(1);
			region.srcOffset().set(sourceX, sourceY, 0);
			region.dstOffset().set(destX, destY, 0);
			region.extent().set(width, height, 1);
			vkCmdCopyImage(cmd, from.image, VK_IMAGE_LAYOUT_GENERAL, to.image, VK_IMAGE_LAYOUT_GENERAL, region);
		}
	}

	@Override
	public void presentTexture(GpuTextureView texture) {
		presented = (VulkanTexture) texture.texture();
	}

	// ---- fences e consultas ----

	@Override
	public GpuFence createFence() {
		long value = prologue == null && commands == null ? next - 1 : next;
		return new GpuFence() {
			private boolean closed;

			@Override
			public boolean awaitCompletion(long timeoutMs) {
				if (closed) return true;
				if (value >= next) { // ainda não enviado
					if (timeoutMs == 0) return false;
					if (pass != null) throw new IllegalStateException("Espera por uma fence do próprio passe em gravação");
					flush(null);
				}
				long nanos = timeoutMs > Long.MAX_VALUE / 1_000_000 ? Long.MAX_VALUE : timeoutMs * 1_000_000;
				return device.waitFor(value, nanos);
			}

			@Override
			public void close() {
				closed = true;
			}
		};
	}

	@Override
	public GpuQuery timerQueryBegin() {
		int index = query++ % QUERIES;
		VkCommandBuffer cmd = commands();
		vkCmdResetQueryPool(cmd, queries, index * 2, 2);
		vkCmdWriteTimestamp2(cmd, VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, queries, index * 2);
		return new TimerQuery(index);
	}

	@Override
	public void timerQueryEnd(GpuQuery query) {
		TimerQuery timer = (TimerQuery) query;
		vkCmdWriteTimestamp2(commands(), VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, queries, timer.index * 2 + 1);
		timer.value = next;
	}

	private final class TimerQuery implements GpuQuery {
		private final int index;
		private long value = Long.MAX_VALUE;

		TimerQuery(int index) {
			this.index = index;
		}

		@Override
		public OptionalLong getValue() {
			if (device.completed() < value) return OptionalLong.empty();
			try (MemoryStack stack = MemoryStack.stackPush()) {
				var out = stack.mallocLong(2);
				if (vkGetQueryPoolResults(device.handle, queries, index * 2, 2, out, 8, VK_QUERY_RESULT_64_BIT) != VK_SUCCESS) return OptionalLong.empty();
				return OptionalLong.of((long) ((out.get(1) - out.get(0)) * (double) device.timestampPeriod));
			}
		}

		@Override
		public void close() {}
	}

	/** Com a GPU já ociosa. */
	void destroy() {
		garbage.forEach(g -> g.item.run());
		garbage.clear();
		usedStaging.forEach(s -> freeStaging.add(s.item));
		if (staging != null) freeStaging.add(staging);
		for (Staging s : freeStaging) vmaDestroyBuffer(device.allocator, s.buffer, s.allocation);
		vkDestroyQueryPool(device.handle, queries, null);
		vkDestroyCommandPool(device.handle, pool, null);
	}
}
