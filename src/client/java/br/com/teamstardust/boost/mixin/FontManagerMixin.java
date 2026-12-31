package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.FloatingTexts;
import br.com.teamstardust.boost.SignTexts;
import net.minecraft.client.gui.font.FontManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Recarregar fontes troca os atlas de glifos que o texto pronto das placas e o flutuante usam. */
@Mixin(FontManager.class)
abstract class FontManagerMixin {
	@Inject(method = {"apply", "updateOptions"}, at = @At("RETURN"))
	private void stardust$fontsChanged(CallbackInfo ci) {
		SignTexts.fontsChanged();
		FloatingTexts.clear();
	}
}
