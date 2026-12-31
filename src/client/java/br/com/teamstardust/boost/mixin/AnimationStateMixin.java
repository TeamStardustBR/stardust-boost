package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.Animations;
import br.com.teamstardust.boost.StardustBoost;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.client.renderer.texture.SpriteContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Pula o desenho de quem não está em uso; o tick do jogo segue igual, então a fase não muda. */
@Mixin(SpriteContents.AnimationState.class)
abstract class AnimationStateMixin implements Animations.State {
	@Shadow private boolean isDirty;
	@Unique private Animations.Usage stardust$usage;

	@Shadow
	public abstract boolean needsToDraw();

	@Override
	public void stardust$usage(Animations.Usage usage) {
		stardust$usage = usage;
	}

	@Override
	public void stardust$plan(boolean always) {
		if (stardust$usage == null) return;
		// com o pulo da vez anterior a resposta do jogo se perderia
		stardust$usage.resume();
		if (stardust$usage.plan(StardustBoost.ticks, needsToDraw(), always)) isDirty = true;
	}

	@ModifyReturnValue(method = "needsToDraw", at = @At("RETURN"))
	private boolean stardust$skip(boolean needs) {
		return needs && (stardust$usage == null || !stardust$usage.skip());
	}
}
