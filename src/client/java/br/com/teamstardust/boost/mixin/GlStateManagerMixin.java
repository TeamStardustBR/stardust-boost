package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.GlHills;
import com.mojang.blaze3d.opengl.GlStateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Guarda o programa ativo: perguntar ao driver obriga a thread dele a alcançar a nossa. */
@Mixin(GlStateManager.class)
abstract class GlStateManagerMixin {
	@Inject(method = "_glUseProgram", at = @At("HEAD"))
	private static void stardust$rememberProgram(int program, CallbackInfo ci) {
		GlHills.currentProgram = program;
	}
}
