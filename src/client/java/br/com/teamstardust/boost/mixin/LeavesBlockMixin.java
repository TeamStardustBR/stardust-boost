package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StardustBoost;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.level.block.LeavesBlock;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** O jogo só pula a face entre duas folhas com folhas opacas; aqui vale também para as transparentes. */
@Mixin(LeavesBlock.class)
abstract class LeavesBlockMixin {
	@ModifyExpressionValue(method = "skipRendering", at = @At(value = "FIELD", target = "Lnet/minecraft/world/level/block/LeavesBlock;cutoutLeaves:Z", opcode = Opcodes.GETSTATIC))
	private boolean stardust$skipInner(boolean cutoutLeaves) {
		return cutoutLeaves && !(StardustBoost.enabled && StardustBoost.leaves);
	}
}
