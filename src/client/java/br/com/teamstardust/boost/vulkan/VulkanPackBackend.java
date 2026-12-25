package br.com.teamstardust.boost.vulkan;

import br.com.teamstardust.boost.pack.PackBackend;
import br.com.teamstardust.boost.pack.PixelFormat;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.systems.RenderPassBackend;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import java.util.OptionalDouble;

/** O lado Vulkan de {@link PackBackend}. */
public final class VulkanPackBackend implements PackBackend {
	private VulkanPackBackend() {}

	public static PackBackend create() {
		return new VulkanPackBackend();
	}

	@Override
	public GpuTexture texture(String label, PixelFormat format, int width, int height, int mips) {
		int usage = GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT;
		return VulkanDevice.current.createTexture(label, usage, TextureFormat.RGBA8, format.vulkan, width, height, 1, mips);
	}

	@Override
	public GpuSampler compareSampler() {
		return new VulkanSampler(VulkanDevice.current, AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.LINEAR,
			1, OptionalDouble.of(0), true);
	}

	@Override
	public RenderPassBackend pass(CommandEncoderBackend encoder, String label, GpuTextureView[] colors, GpuTextureView depth) {
		return ((VulkanEncoder) encoder).createRenderPass(label, colors, depth);
	}

	@Override
	public void release() {}
}
