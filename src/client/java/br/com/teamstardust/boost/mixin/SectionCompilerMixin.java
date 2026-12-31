package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StaticModels;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.BufferBuilder;
import java.util.Map;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Põe baús, camas, shulkers e placas parados na malha. */
@Mixin(SectionCompiler.class)
abstract class SectionCompilerMixin {
	@Shadow @Final private BlockEntityRenderDispatcher blockEntityRenderer;

	@Shadow
	private BufferBuilder getOrBeginLayer(Map<ChunkSectionLayer, BufferBuilder> started, SectionBufferBuilderPack buffers, ChunkSectionLayer layer) {
		throw new AssertionError();
	}

	@WrapOperation(method = "compile", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/SectionCompiler;handleBlockEntity(Lnet/minecraft/client/renderer/chunk/SectionCompiler$Results;Lnet/minecraft/world/level/block/entity/BlockEntity;)V"))
	private void stardust$staticModel(SectionCompiler self, SectionCompiler.Results results, BlockEntity blockEntity, Operation<Void> original,
			@Local(argsOnly = true) RenderSectionRegion region, @Local(argsOnly = true) SectionBufferBuilderPack builders,
			@Local Map<ChunkSectionLayer, BufferBuilder> started, @Local BlockState state) {
		if (!StaticModels.mesh(blockEntityRenderer, region, (StaticModels.SignResults) (Object) results, blockEntity.getBlockPos(), state, blockEntity,
				layer -> getOrBeginLayer(started, builders, layer))) {
			original.call(self, results, blockEntity);
		}
	}
}
