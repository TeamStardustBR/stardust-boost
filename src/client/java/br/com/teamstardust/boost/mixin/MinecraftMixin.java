package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.Benchmark;
import br.com.teamstardust.boost.FrameQueue;
import br.com.teamstardust.boost.GraphicsScreen;
import br.com.teamstardust.boost.ImmediateUploads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Inject(method = "renderFrame", at = @At("HEAD"))
	private void stardust$frameStart(boolean advanceGameTime, CallbackInfo ci) {
		ImmediateUploads.beginFrame();
	}

	@Inject(method = "renderFrame", at = @At("TAIL"))
	private void stardust$frameDone(boolean advanceGameTime, CallbackInfo ci) {
		FrameQueue.endFrame();
		Benchmark.onFrame((Minecraft) (Object) this);
		ImmediateUploads.endFrame();
	}

	@ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
	private Screen stardust$graphicsScreen(Screen screen) {
		return GraphicsScreen.replace(screen, (Minecraft) (Object) this);
	}
}
