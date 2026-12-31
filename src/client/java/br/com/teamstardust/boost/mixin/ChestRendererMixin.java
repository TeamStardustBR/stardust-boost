package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StaticModels;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.ChestRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChestRenderer.class)
abstract class ChestRendererMixin {
	/** Recriado a cada recarga de recursos. */
	@Inject(method = "<init>", at = @At("RETURN"))
	private void stardust$bake(BlockEntityRendererProvider.Context context, CallbackInfo ci) {
		StaticModels.bake(context);
	}
}
