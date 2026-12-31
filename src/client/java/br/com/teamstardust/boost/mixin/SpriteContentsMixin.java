package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.Animations;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Cria o registro de uso junto com a animação: texturas paradas ficam sem. */
@Mixin(SpriteContents.class)
abstract class SpriteContentsMixin implements Animations.Holder {
	@Unique private Animations.Usage stardust$usage;

	@Override
	public Animations.Usage stardust$usage() {
		return stardust$usage;
	}

	@ModifyReturnValue(method = "createAnimationState", at = @At("RETURN"))
	private SpriteContents.AnimationState stardust$track(SpriteContents.AnimationState state) {
		if (state != null) ((Animations.State) state).stardust$usage(stardust$usage = new Animations.Usage());
		return state;
	}
}
