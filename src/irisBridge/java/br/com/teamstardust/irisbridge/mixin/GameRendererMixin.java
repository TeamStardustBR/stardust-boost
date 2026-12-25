package br.com.teamstardust.irisbridge.mixin;

import net.caffeinemc.mods.sodium.client.util.GameRendererStorage;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin implements GameRendererStorage {
	@Unique
	private final Matrix4f stardust$projection = new Matrix4f();

	/** A projeção do mundo neste quadro, já com balanço da câmera e náusea. */
	@ModifyArg(method = "renderLevel", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/ProjectionMatrixBuffer;getBuffer(Lorg/joml/Matrix4f;)Lcom/mojang/blaze3d/buffers/GpuBufferSlice;"))
	private Matrix4f stardust$capture(Matrix4f projection) {
		stardust$projection.set(projection);
		return projection;
	}

	@Override
	public Matrix4fc sodium$getProjectionMatrix() {
		return stardust$projection;
	}
}
