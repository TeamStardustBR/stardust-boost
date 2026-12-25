package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StardustBoost;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.server.level.ThrottlingChunkTaskDispatcher;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** O mundo local só carrega 4 chunks por vez, o que deixa quase todas as threads paradas. */
@Mixin(ThrottlingChunkTaskDispatcher.class)
abstract class ThrottlingChunkTaskDispatcherMixin {
	@ModifyExpressionValue(method = "popTasks", at = @At(value = "FIELD", opcode = Opcodes.GETFIELD,
		target = "Lnet/minecraft/server/level/ThrottlingChunkTaskDispatcher;maxChunksInExecution:I"))
	private int stardust$moreAtOnce(int max) {
		return StardustBoost.enabled && StardustBoost.chunks ? Math.max(max, StardustBoost.CHUNKS_AT_ONCE) : max;
	}
}
