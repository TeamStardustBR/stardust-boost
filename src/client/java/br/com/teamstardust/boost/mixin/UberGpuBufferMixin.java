package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.TerrainRenderer;
import com.mojang.blaze3d.vertex.UberGpuBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Todo upload libera a chave antes de alocar, então {@code freeAllocation} cobre uploads e remoções. */
@Mixin(UberGpuBuffer.class)
abstract class UberGpuBufferMixin {
	@Inject(method = {"freeAllocation", "close"}, at = @At("HEAD"))
	private void stardust$invalidate(CallbackInfo ci) {
		TerrainRenderer.epoch++;
	}
}
