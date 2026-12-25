package br.com.teamstardust.boost.pack;

import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.systems.RenderPassBackend;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;

/** O que as interfaces do jogo não fazem: formatos próprios, vários alvos, mipmaps e amostrador de sombra. */
public interface PackBackend {
	/** Textura de cor, amostrável e usável como alvo. */
	GpuTexture texture(String label, PixelFormat format, int width, int height, int mips);

	/** Amostrador com comparação {@code <=}, para sampler2DShadow. */
	GpuSampler compareSampler();

	/**
	 * Passe com vários alvos de cor (todos do mesmo tamanho), sem limpar nada.
	 *
	 * @param depth pode ser nulo
	 */
	RenderPassBackend pass(CommandEncoderBackend encoder, String label, GpuTextureView[] colors, GpuTextureView depth);

	/** No passe aberto, só os anexos com bit em {@code writes} recebem cor (no Vulkan isso é do pipeline). */
	default void writes(int attachments, int writes) {}

	/** Libera o que o backend guardou para os alvos atuais. */
	void release();
}
