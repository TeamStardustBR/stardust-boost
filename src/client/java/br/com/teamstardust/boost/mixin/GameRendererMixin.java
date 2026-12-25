package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.HudCache;
import br.com.teamstardust.boost.StardustBoost;
import br.com.teamstardust.boost.pack.Shaders;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import net.minecraft.client.renderer.Projection;
import net.minecraft.client.renderer.ProjectionMatrixBuffer;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.joml.Matrix4f;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.textures.GpuTexture;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
	@Shadow @Final private Minecraft minecraft;
	@Shadow @Final private FeatureRenderDispatcher featureRenderDispatcher;
	@Shadow @Final private RenderBuffers renderBuffers;

	@WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"))
	private GpuBufferSlice stardust$worldProjection(ProjectionMatrixBuffer buffer, Matrix4f matrix, Operation<GpuBufferSlice> original) {
		Shaders.projection(matrix);
		return original.call(buffer, matrix);
	}

	/** Com shader pack a mão divide a profundidade com o mundo, achatada para ficar sempre na frente. */
	@WrapOperation(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lnet/minecraft/client/renderer/Projection;)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"))
	private GpuBufferSlice stardust$handProjection(ProjectionMatrixBuffer buffer, Projection projection, Operation<GpuBufferSlice> original) {
		if (!Shaders.inWorld()) return original.call(buffer, projection);
		return buffer.getBuffer(new Matrix4f().scale(1, 1, 0.125f).mul(projection.getMatrix(new Matrix4f())));
	}

	@WrapWithCondition(method = "renderLevel", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/CommandEncoder;clearDepthTexture(Lcom/mojang/blaze3d/textures/GpuTexture;D)V"))
	private boolean stardust$keepDepthForHand(CommandEncoder encoder, GpuTexture depth, double value) {
		if (!Shaders.inWorld()) return true;
		Shaders.beforeHand();
		return false;
	}

	/** Os composites vêm depois da mão e antes dos efeitos de tela (fogo, bloco na cara). */
	@Inject(method = "renderLevel", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/ScreenEffectRenderer;renderScreenEffect(ZZFLnet/minecraft/client/renderer/SubmitNodeCollector;Z)V"))
	private void stardust$composite(DeltaTracker delta, CallbackInfo ci) {
		if (!Shaders.inWorld()) return;
		featureRenderDispatcher.renderAllFeatures();
		renderBuffers.bufferSource().endBatch();
		Shaders.endWorld();
	}

	@Inject(method = "extractGui", at = @At("HEAD"), cancellable = true)
	private void stardust$reuseHud(DeltaTracker delta, boolean inLevel, boolean resourcesLoaded, CallbackInfo ci) {
		if (HudCache.beginFrame(minecraft, inLevel)) ci.cancel();
	}

	/** Com um mundo na tela, o LevelRenderer limpa este mesmo alvo de novo antes de desenhar. */
	@WrapWithCondition(method = "render", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/CommandEncoder;clearColorAndDepthTextures(Lcom/mojang/blaze3d/textures/GpuTexture;ILcom/mojang/blaze3d/textures/GpuTexture;D)V"))
	private boolean stardust$skipDoubleClear(CommandEncoder encoder, GpuTexture color, int argb, GpuTexture depth, double depthValue, DeltaTracker delta, boolean advanceGameTime) {
		return !(StardustBoost.enabled && advanceGameTime && minecraft.level != null && minecraft.isGameLoadFinished());
	}
}
