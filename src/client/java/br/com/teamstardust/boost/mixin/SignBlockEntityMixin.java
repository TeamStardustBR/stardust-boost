package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.SignTexts;
import br.com.teamstardust.boost.StaticModels;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.storage.ValueInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Texto que aparece ou some por pacote não marca a seção para remontar. */
@Mixin(SignBlockEntity.class)
abstract class SignBlockEntityMixin {
	@Unique private boolean stardust$gameDrew;

	@Inject(method = "loadAdditional", at = @At("HEAD"))
	private void stardust$before(ValueInput input, CallbackInfo ci) {
		stardust$gameDrew = SignTexts.gameDraws((SignBlockEntity) (Object) this);
	}

	@Inject(method = "loadAdditional", at = @At("RETURN"))
	private void stardust$after(ValueInput input, CallbackInfo ci) {
		SignBlockEntity sign = (SignBlockEntity) (Object) this;
		if (sign.getLevel() != null && sign.getLevel().isClientSide()) StaticModels.signLoaded(sign, stardust$gameDrew);
	}
}
