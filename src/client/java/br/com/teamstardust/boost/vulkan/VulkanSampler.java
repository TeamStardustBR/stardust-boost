package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.vulkan.VK13.*;

import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import java.util.OptionalDouble;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkSamplerCreateInfo;

final class VulkanSampler extends GpuSampler {
	private final VulkanDevice device;
	private final AddressMode addressModeU, addressModeV;
	private final FilterMode minFilter, magFilter;
	private final int maxAnisotropy;
	private final OptionalDouble maxLod;
	final long handle;
	private boolean closed;

	VulkanSampler(VulkanDevice device, AddressMode addressModeU, AddressMode addressModeV, FilterMode minFilter, FilterMode magFilter,
			int maxAnisotropy, OptionalDouble maxLod) {
		this(device, addressModeU, addressModeV, minFilter, magFilter, maxAnisotropy, maxLod, false);
	}

	/** @param compare para sampler2DShadow */
	VulkanSampler(VulkanDevice device, AddressMode addressModeU, AddressMode addressModeV, FilterMode minFilter, FilterMode magFilter,
			int maxAnisotropy, OptionalDouble maxLod, boolean compare) {
		this.device = device;
		this.addressModeU = addressModeU;
		this.addressModeV = addressModeV;
		this.minFilter = minFilter;
		this.magFilter = magFilter;
		this.maxAnisotropy = maxAnisotropy;
		this.maxLod = maxLod;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VkSamplerCreateInfo.calloc(stack).sType$Default()
				.minFilter(filter(minFilter)).magFilter(filter(magFilter))
				.mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR) // o jogo usa *_MIPMAP_LINEAR nos dois filtros
				.addressModeU(address(addressModeU)).addressModeV(address(addressModeV)).addressModeW(VK_SAMPLER_ADDRESS_MODE_REPEAT)
				.anisotropyEnable(maxAnisotropy > 1).maxAnisotropy(maxAnisotropy)
				.maxLod((float) maxLod.orElse(VK_LOD_CLAMP_NONE))
				.compareEnable(compare).compareOp(VK_COMPARE_OP_LESS_OR_EQUAL);
			var out = stack.mallocLong(1);
			Vk.check(vkCreateSampler(device.handle, info, null, out), "vkCreateSampler");
			handle = out.get(0);
		}
		device.live.add(this);
	}

	private static int filter(FilterMode mode) {
		return mode == FilterMode.LINEAR ? VK_FILTER_LINEAR : VK_FILTER_NEAREST;
	}

	private static int address(AddressMode mode) {
		return mode == AddressMode.REPEAT ? VK_SAMPLER_ADDRESS_MODE_REPEAT : VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
	}

	@Override
	public AddressMode getAddressModeU() {
		return addressModeU;
	}

	@Override
	public AddressMode getAddressModeV() {
		return addressModeV;
	}

	@Override
	public FilterMode getMinFilter() {
		return minFilter;
	}

	@Override
	public FilterMode getMagFilter() {
		return magFilter;
	}

	@Override
	public int getMaxAnisotropy() {
		return maxAnisotropy;
	}

	@Override
	public OptionalDouble getMaxLod() {
		return maxLod;
	}

	boolean isClosed() {
		return closed;
	}

	@Override
	public void close() {
		if (closed || device.closed) return;
		closed = true;
		device.live.remove(this);
		device.encoder.defer(this::destroy);
	}

	void destroy() {
		vkDestroySampler(device.handle, handle, null);
	}
}
