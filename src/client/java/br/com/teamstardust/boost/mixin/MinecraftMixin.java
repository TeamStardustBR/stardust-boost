package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.Benchmark;
import br.com.teamstardust.boost.pack.Shaders;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Inject(method = "renderFrame", at = @At("TAIL"))
	private void stardust$frameDone(boolean advanceGameTime, CallbackInfo ci) {
		Shaders.frame((Minecraft) (Object) this);
		Benchmark.onFrame((Minecraft) (Object) this);
	}
}
