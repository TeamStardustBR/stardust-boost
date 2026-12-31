package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.EntityVertices;
import br.com.teamstardust.boost.StardustBoost;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(QuadParticleRenderState.class)
abstract class QuadParticleRenderStateMixin {
	@Inject(method = "renderRotatedQuad", at = @At("HEAD"), cancellable = true)
	private void stardust$write(VertexConsumer builder, float x, float y, float z, float xRot, float yRot, float zRot, float wRot, float scale,
			float u0, float u1, float v0, float v1, int color, int light, CallbackInfo ci) {
		if (!StardustBoost.enabled || !StardustBoost.particles || builder.getClass() != BufferBuilder.class || !EntityVertices.supported()) return;
		long address = ((EntityVertices.Batch) builder).stardust$reserve(DefaultVertexFormat.PARTICLE, 4);
		if (address == -1) return;
		EntityVertices.writeParticle(address, x, y, z, new Quaternionf(xRot, yRot, zRot, wRot), scale, u0, u1, v0, v1, color, light);
		ci.cancel();
	}
}
