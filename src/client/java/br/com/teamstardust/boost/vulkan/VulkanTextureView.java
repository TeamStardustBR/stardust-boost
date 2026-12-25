package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.vulkan.VK13.*;

import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;

final class VulkanTextureView extends GpuTextureView {
	private final VulkanDevice device;
	final long handle;
	private boolean closed;

	VulkanTextureView(VulkanDevice device, VulkanTexture texture, int baseMipLevel, int mipLevels) {
		super(texture, baseMipLevel, mipLevels);
		this.device = device;
		boolean cube = (texture.usage() & GpuTexture.USAGE_CUBEMAP_COMPATIBLE) != 0;
		this.handle = texture.createView(cube ? VK_IMAGE_VIEW_TYPE_CUBE : VK_IMAGE_VIEW_TYPE_2D, baseMipLevel, mipLevels, cube ? 6 : 1);
		texture.addView();
		device.live.add(this);
	}

	@Override
	public VulkanTexture texture() {
		return (VulkanTexture) super.texture();
	}

	@Override
	public boolean isClosed() {
		return closed;
	}

	@Override
	public void close() {
		if (closed || device.closed) return;
		closed = true;
		device.live.remove(this);
		device.encoder.defer(this::destroy);
		texture().removeView();
	}

	void destroy() {
		vkDestroyImageView(device.handle, handle, null);
	}
}
