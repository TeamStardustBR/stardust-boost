package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StaticModels;
import net.minecraft.client.renderer.blockentity.state.SignRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(SignRenderState.class)
abstract class SignRenderStateMixin implements StaticModels.SignState {
	@Unique private boolean stardust$baked;

	@Override
	public boolean stardust$baked() {
		return stardust$baked;
	}

	@Override
	public void stardust$bake() {
		stardust$baked = true;
	}
}
