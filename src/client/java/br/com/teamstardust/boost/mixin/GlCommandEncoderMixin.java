package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StardustBoost;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * O jogo volta ao framebuffer 0 depois de cada passe, embora o passe seguinte sempre vincule o seu.
 * Sem essa volta, passes seguidos no mesmo alvo não trocam de framebuffer (o GlStateManager filtra a repetição).
 */
@Mixin(targets = "com.mojang.blaze3d.opengl.GlCommandEncoder") // classe não pública
abstract class GlCommandEncoderMixin {
	@WrapWithCondition(
		method = {
			"finishRenderPass",
			"clearColorAndDepthTextures(Lcom/mojang/blaze3d/textures/GpuTexture;ILcom/mojang/blaze3d/textures/GpuTexture;D)V",
			"clearColorAndDepthTextures(Lcom/mojang/blaze3d/textures/GpuTexture;ILcom/mojang/blaze3d/textures/GpuTexture;DIIII)V",
			"clearColorTexture",
			"clearDepthTexture"
		},
		at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/opengl/GlStateManager;_glBindFramebuffer(II)V")
	)
	private boolean stardust$skipUnbind(int target, int framebuffer) {
		return framebuffer != 0 || !StardustBoost.enabled;
	}
}
