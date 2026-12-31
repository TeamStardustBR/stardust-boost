package br.com.teamstardust.boost.mixin;

import net.minecraft.client.GraphicsPreset;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.screens.options.OptionsSubScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** O perfil Low mantém as folhas transparentes, para os troncos aparecerem; o jogo reaplica o perfil ao abrir, por isso não basta mudar na tela. */
@Mixin(GraphicsPreset.class)
abstract class GraphicsPresetMixin {
	@ModifyVariable(method = "set", at = @At("HEAD"), argsOnly = true)
	private Object stardust$leaves(Object value, OptionsSubScreen screen, OptionInstance<?> option) {
		return (Object) this == GraphicsPreset.FAST && option == Minecraft.getInstance().options.cutoutLeaves() ? Boolean.TRUE : value;
	}
}
