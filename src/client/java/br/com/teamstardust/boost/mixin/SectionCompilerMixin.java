package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StaticModels;
import br.com.teamstardust.boost.pack.Shaders;
import br.com.teamstardust.boost.pack.TerrainFormat;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.util.Map;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Põe baús, camas, shulkers e placas parados na malha. Com shader pack, anota o bloco de cada face e estende os vértices no fim da compilação. */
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

	@Inject(method = "compile", at = @At("HEAD"))
	private void stardust$begin(CallbackInfoReturnable<SectionCompiler.Results> cir) {
		if (Shaders.configuredPack()) TerrainFormat.begin();
	}

	@Inject(method = "compile", at = @At("RETURN"))
	private void stardust$expand(SectionPos sectionPos, RenderSectionRegion region, VertexSorting sorting, SectionBufferBuilderPack builders,
			CallbackInfoReturnable<SectionCompiler.Results> cir) {
		if (Shaders.configuredPack()) TerrainFormat.finish(cir.getReturnValue(), builders);
	}

	@Inject(method = "getOrBeginLayer", at = @At("RETURN"))
	private void stardust$quad(Map<ChunkSectionLayer, BufferBuilder> started, SectionBufferBuilderPack buffers, ChunkSectionLayer layer,
			CallbackInfoReturnable<BufferBuilder> cir) {
		if (Shaders.configuredPack()) TerrainFormat.quad(layer, ((BufferBuilderAccessor) cir.getReturnValue()).stardust$vertices());
	}

	@WrapOperation(method = "compile", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/FluidRenderer;tesselate(Lnet/minecraft/client/renderer/block/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/client/renderer/block/FluidRenderer$Output;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/material/FluidState;)V"))
	private void stardust$fluid(FluidRenderer renderer, BlockAndTintGetter level, BlockPos pos, FluidRenderer.Output output, BlockState state,
			FluidState fluid, Operation<Void> original) {
		if (Shaders.configuredPack()) TerrainFormat.block(fluid.createLegacyBlock()); // o fluido de um bloco encharcado é água, não o bloco
		original.call(renderer, level, pos, output, state, fluid);
	}

	@WrapOperation(method = "compile", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/ModelBlockRenderer;tesselateBlock(Lnet/minecraft/client/renderer/block/BlockQuadOutput;FFFLnet/minecraft/client/renderer/block/BlockAndTintGetter;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/client/renderer/block/dispatch/BlockStateModel;J)V"))
	private void stardust$model(ModelBlockRenderer renderer, BlockQuadOutput output, float x, float y, float z, BlockAndTintGetter level, BlockPos pos,
			BlockState state, BlockStateModel model, long seed, Operation<Void> original) {
		if (Shaders.configuredPack()) TerrainFormat.block(state);
		original.call(renderer, output, x, y, z, level, pos, state, model, seed);
	}
}
