package br.com.teamstardust.irisbridge.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Sem os shaders de terreno, ativar um pacote cairia em classes que não existem. */
@Mixin(targets = "net.irisshaders.iris.config.IrisConfig", remap = false)
abstract class IrisConfigMixin {
	@Unique
	private static final SystemToast.SystemToastId TOAST = new SystemToast.SystemToastId();

	@Inject(method = "areShadersEnabled", at = @At("HEAD"), cancellable = true, remap = false)
	private void stardust$off(CallbackInfoReturnable<Boolean> cir) {
		cir.setReturnValue(false);
	}

	// o campo só muda por load(): assim save() regrava o que o usuário tinha no iris.properties
	@Inject(method = "setShadersEnabled", at = @At("HEAD"), cancellable = true, remap = false)
	private void stardust$keep(boolean enabled, CallbackInfo ci) {
		ci.cancel();
		if (!enabled) return;
		String message = "Shaders ainda não são compatíveis com o Stardust Boost; continuam desativados.";
		LoggerFactory.getLogger("stardust-iris-bridge").warn(message);
		SystemToast.addOrUpdate(Minecraft.getInstance().getToastManager(), TOAST,
			Component.literal("Stardust Boost"), Component.literal(message));
	}
}
