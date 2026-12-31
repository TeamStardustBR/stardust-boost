package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StaticModels;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.EnderChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin({ChestBlockEntity.class, EnderChestBlockEntity.class, ShulkerBoxBlockEntity.class})
abstract class LidMixin {
	@Inject(method = "triggerEvent", at = @At("HEAD"))
	private void stardust$lid(int event, int openers, CallbackInfoReturnable<Boolean> cir) {
		if (event == 1) StaticModels.lid((BlockEntity) (Object) this, openers > 0);
	}
}
