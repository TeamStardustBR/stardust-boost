package br.com.teamstardust.boost.pack;

import com.mojang.blaze3d.opengl.GlSampler;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.systems.RenderPassBackend;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL12C;
import org.lwjgl.opengl.GL14C;
import org.lwjgl.opengl.GL20C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL33C;

/** FBOs próprios por cima do passe do jogo. */
final class GlPackBackend implements PackBackend {
	private static final int TEXTURE_2D = GL11C.GL_TEXTURE_2D, FRAMEBUFFER = GL30C.GL_FRAMEBUFFER;
	private final Map<String, Integer> framebuffers = new HashMap<>();

	@Override
	public GpuTexture texture(String label, PixelFormat format, int width, int height, int mips) {
		int id = GlStateManager._genTexture();
		GlStateManager._bindTexture(id);
		for (int level = 0; level < mips; level++) {
			GlStateManager._texImage2D(TEXTURE_2D, level, format.glInternal, Math.max(1, width >> level), Math.max(1, height >> level), 0,
				format.glFormat, format.glType, (ByteBuffer) null);
		}
		GlStateManager._texParameter(TEXTURE_2D, GL12C.GL_TEXTURE_MAX_LEVEL, mips - 1);
		int usage = GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_TEXTURE_BINDING | GpuTexture.USAGE_RENDER_ATTACHMENT;
		// o formato do jogo aqui é só de fachada: não há enum para os formatos do pacote
		return new GlTexture(usage, label, TextureFormat.RGBA8, width, height, 1, mips, id) {};
	}

	@Override
	public GpuSampler compareSampler() {
		GpuSampler sampler = RenderSystem.getDevice().createSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR,
			FilterMode.LINEAR, 1, OptionalDouble.of(0));
		int id = ((GlSampler) sampler).getId();
		GL33C.glSamplerParameteri(id, GL14C.GL_TEXTURE_COMPARE_MODE, GL30C.GL_COMPARE_REF_TO_TEXTURE);
		GL33C.glSamplerParameteri(id, GL14C.GL_TEXTURE_COMPARE_FUNC, GL11C.GL_LEQUAL);
		return sampler;
	}

	@Override
	public RenderPassBackend pass(CommandEncoderBackend encoder, String label, GpuTextureView[] colors, GpuTextureView depth) {
		RenderPassBackend pass = encoder.createRenderPass(() -> label, colors[0], OptionalInt.empty(), depth, OptionalDouble.empty());
		StringBuilder key = new StringBuilder();
		for (GpuTextureView color : colors) key.append(((GlTexture) color.texture()).glId()).append(':').append(color.baseMipLevel()).append(',');
		if (depth != null) key.append('d').append(((GlTexture) depth.texture()).glId());
		int[] buffers = new int[colors.length];
		for (int i = 0; i < colors.length; i++) buffers[i] = GL30C.GL_COLOR_ATTACHMENT0 + i;
		Integer framebuffer = framebuffers.get(key.toString());
		if (framebuffer == null) {
			framebuffer = GlStateManager.glGenFramebuffers();
			GlStateManager._glBindFramebuffer(FRAMEBUFFER, framebuffer);
			for (int i = 0; i < colors.length; i++) {
				GlStateManager._glFramebufferTexture2D(FRAMEBUFFER, buffers[i], TEXTURE_2D, ((GlTexture) colors[i].texture()).glId(), colors[i].baseMipLevel());
			}
			if (depth != null) {
				GlStateManager._glFramebufferTexture2D(FRAMEBUFFER, GL30C.GL_DEPTH_ATTACHMENT, TEXTURE_2D, ((GlTexture) depth.texture()).glId(), 0);
			}
			framebuffers.put(key.toString(), framebuffer);
		}
		GlStateManager._glBindFramebuffer(FRAMEBUFFER, framebuffer);
		GL20C.glDrawBuffers(buffers);
		return pass;
	}

	@Override
	public void writes(int attachments, int writes) {
		int[] buffers = new int[attachments];
		for (int i = 0; i < attachments; i++) buffers[i] = (writes >> i & 1) != 0 ? GL30C.GL_COLOR_ATTACHMENT0 + i : GL11C.GL_NONE;
		GL20C.glDrawBuffers(buffers);
	}

	@Override
	public void release() {
		framebuffers.values().forEach(GlStateManager::_glDeleteFramebuffers);
		framebuffers.clear();
	}
}
