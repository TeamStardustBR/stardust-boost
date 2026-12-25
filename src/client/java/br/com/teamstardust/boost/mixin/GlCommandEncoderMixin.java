package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StardustBoost;
import br.com.teamstardust.boost.TerrainBatch;
import br.com.teamstardust.boost.TerrainRenderer;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.opengl.GlRenderPass;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.Collection;
import java.util.List;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * O jogo volta ao framebuffer 0 depois de cada passe, embora o passe seguinte sempre vincule o seu.
 * Sem essa volta, passes seguidos no mesmo alvo não trocam de framebuffer (o GlStateManager filtra a repetição).
 */
@Mixin(targets = "com.mojang.blaze3d.opengl.GlCommandEncoder") // classe não pública
abstract class GlCommandEncoderMixin {
	@Shadow
	private boolean trySetup(GlRenderPass renderPass, Collection<String> dynamicUniforms) {
		throw new AssertionError();
	}

	@Inject(method = "executeDrawMultiple", at = @At("HEAD"), cancellable = true)
	private void stardust$multiDraw(GlRenderPass renderPass, Collection<?> draws, GpuBuffer defaultIndexBuffer, VertexFormat.IndexType defaultIndexType,
			Collection<String> dynamicUniforms, Object uniformArgument, CallbackInfo ci) {
		if (draws instanceof TerrainBatch batch) {
			if (trySetup(renderPass, List.of())) TerrainRenderer.draw(batch, defaultIndexBuffer, defaultIndexType);
			ci.cancel();
		}
	}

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
