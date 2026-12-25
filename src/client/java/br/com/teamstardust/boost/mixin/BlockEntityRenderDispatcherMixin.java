package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.EntityCulling;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(BlockEntityRenderDispatcher.class)
abstract class BlockEntityRenderDispatcherMixin {
	@WrapOperation(method = "tryExtractRenderState", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderer;shouldRender(Lnet/minecraft/world/level/block/entity/BlockEntity;Lnet/minecraft/world/phys/Vec3;)Z"))
	private boolean stardust$cull(BlockEntityRenderer<?, ?> renderer, BlockEntity blockEntity, Vec3 camera, Operation<Boolean> original) {
		return original.call(renderer, blockEntity, camera)
			// shouldRenderOffScreen: modelos que passam muito do bloco, como o raio do sinalizador
			&& (renderer.shouldRenderOffScreen() || !EntityCulling.hidden(blockEntity, new AABB(blockEntity.getBlockPos()).inflate(1.5)));
	}
}
