package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.util.vma.Vma.*;
import static org.lwjgl.vulkan.VK13.*;

import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.TextureFormat;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkImageViewCreateInfo;

final class VulkanTexture extends GpuTexture {
	private final VulkanDevice device;
	final long image, allocation;
	private final long[] attachments;
	private int views;
	private boolean closed;
	/** Difere do formato do jogo nos alvos de shader pack. */
	final int vkFormat;

	VulkanTexture(VulkanDevice device, int usage, String label, TextureFormat format, int vkFormat, int width, int height, int layers, int mipLevels,
			long image, long allocation) {
		super(usage, label, format, width, height, layers, mipLevels);
		this.vkFormat = vkFormat;
		this.device = device;
		this.image = image;
		this.allocation = allocation;
		this.attachments = new long[mipLevels];
	}

	int aspect() {
		return getFormat().hasDepthAspect() ? VK_IMAGE_ASPECT_DEPTH_BIT : VK_IMAGE_ASPECT_COLOR_BIT;
	}

	long createView(int type, int baseMip, int mipLevels, int layers) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VkImageViewCreateInfo.calloc(stack).sType$Default().image(image).viewType(type).format(vkFormat);
			info.subresourceRange().aspectMask(aspect()).baseMipLevel(baseMip).levelCount(mipLevels).layerCount(layers);
			var out = stack.mallocLong(1);
			Vk.check(vkCreateImageView(device.handle, info, null, out), "vkCreateImageView");
			return out.get(0);
		}
	}

	/** View de um nível só, para usar como alvo. */
	long attachment(int mip) {
		if (attachments[mip] == 0) attachments[mip] = createView(VK_IMAGE_VIEW_TYPE_2D, mip, 1, 1);
		return attachments[mip];
	}

	void addView() {
		views++;
	}

	void removeView() {
		if (--views == 0 && closed) release();
	}

	@Override
	public boolean isClosed() {
		return closed;
	}

	/** Como no OpenGL do jogo: a imagem só morre quando a última view também for fechada. */
	@Override
	public void close() {
		if (closed || device.closed) return;
		closed = true;
		if (views == 0) release();
	}

	private void release() {
		device.live.remove(this);
		device.encoder.defer(this::destroy);
	}

	void destroy() {
		for (long view : attachments) if (view != 0) vkDestroyImageView(device.handle, view, null);
		vmaDestroyImage(device.allocator, image, allocation);
	}
}
