package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.CachedMesh;
import br.com.teamstardust.boost.EntityCulling;
import br.com.teamstardust.boost.SignTexts;
import br.com.teamstardust.boost.StardustBoost;
import br.com.teamstardust.boost.StaticModels;
import br.com.teamstardust.boost.TerrainRenderer;
import br.com.teamstardust.boost.pack.Shaders;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.blockentity.state.SignRenderState;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Sem entidades brilhando, não limpa nem mistura em tela cheia o alvo (vazio) de contornos. */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	@Shadow @Final private LevelRenderState levelRenderState;
	@Shadow @Final private ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections;
	@Shadow private SectionRenderDispatcher sectionRenderDispatcher;
	@Unique private boolean stardust$outlineDrawn;
	@Unique private SectionMesh stardust$mesh;

	/** A mesma malha que deu a lista de entidades de bloco: ela é trocada por outra thread. */
	@ModifyExpressionValue(method = "extractVisibleBlockEntities", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSection;getSectionMesh()Lnet/minecraft/client/renderer/chunk/SectionMesh;"))
	private SectionMesh stardust$keepMesh(SectionMesh mesh, @Local SectionRenderDispatcher.RenderSection section,
			@Local(argsOnly = true) Camera camera) {
		if (mesh instanceof CachedMesh cached) SignTexts.add(cached.stardust$signTexts(), section, camera.position());
		return stardust$mesh = mesh;
	}

	@Inject(method = "extractVisibleBlockEntities", at = @At("HEAD"))
	private void stardust$beginTexts(CallbackInfo ci) {
		SignTexts.begin();
	}

	/** Antes das translúcidas, onde o jogo desenha o texto das placas. */
	@Inject(method = "lambda$addMainPass$0", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher;renderTranslucentFeatures()V"))
	private void stardust$signTexts(CallbackInfo ci) {
		SignTexts.render(levelRenderState.cameraRenderState.pos);
	}

	/** Só o laço das seções (ordinal 0): placas não são desenhadas fora da tela. */
	@WrapOperation(method = "extractVisibleBlockEntities", at = @At(value = "INVOKE", ordinal = 0,
		target = "Lnet/minecraft/client/renderer/blockentity/BlockEntityRenderDispatcher;tryExtractRenderState(Lnet/minecraft/world/level/block/entity/BlockEntity;FLnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;)Lnet/minecraft/client/renderer/blockentity/state/BlockEntityRenderState;"))
	private BlockEntityRenderState stardust$bakedSign(BlockEntityRenderDispatcher dispatcher, BlockEntity blockEntity, float partialTicks,
			ModelFeatureRenderer.CrumblingOverlay breakProgress, Operation<BlockEntityRenderState> original) {
		BlockEntityRenderState state = original.call(dispatcher, blockEntity, partialTicks, breakProgress);
		if (state instanceof SignRenderState && stardust$mesh instanceof StaticModels.SignMesh mesh && mesh.stardust$signs() != null
				&& mesh.stardust$signs().contains(blockEntity)) {
			((StaticModels.SignState) state).stardust$bake();
		}
		return state;
	}

	@Inject(method = "prepareChunkRenders", at = @At("HEAD"), cancellable = true)
	private void stardust$prepareTerrain(Matrix4fc modelViewMatrix, CallbackInfoReturnable<ChunkSectionsToRender> cir) {
		ChunkSectionsToRender terrain = TerrainRenderer.prepare(modelViewMatrix, visibleSections, sectionRenderDispatcher);
		if (terrain != null) cir.setReturnValue(terrain);
	}

	@Inject(method = "renderLevel", at = @At("HEAD"))
	private void stardust$beginPack(CallbackInfo ci, @Local(argsOnly = true) DeltaTracker delta, @Local(argsOnly = true) CameraRenderState camera) {
		Shaders.beginWorld(camera, levelRenderState.skyRenderState, delta.getGameTimeDeltaPartialTick(false));
	}

	/** Os alvos separados do modo Fabulous não entram nos anexos do pacote. */
	@Inject(method = "getTransparencyChain", at = @At("HEAD"), cancellable = true)
	private void stardust$singleTarget(CallbackInfoReturnable<PostChain> cir) {
		if (Shaders.active()) cir.setReturnValue(null);
	}

	@Inject(method = "onResourceManagerReload", at = @At("TAIL"))
	private void stardust$reloadPack(CallbackInfo ci) {
		Shaders.reload();
		SignTexts.reload();
	}

	@Inject(method = "extractVisibleEntities", at = @At("HEAD"))
	private void stardust$beginCulling(CallbackInfo ci, @Local(argsOnly = true) Camera camera) {
		EntityCulling.beginFrame(camera.position());
	}

	@ModifyExpressionValue(method = "lambda$addMainPass$0", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;shouldShowEntityOutlines()Z"))
	private boolean stardust$clearOnlyIfGlowing(boolean show) {
		// guardado aqui porque o estado é zerado antes de doEntityOutline
		return stardust$outlineDrawn = show && (levelRenderState.haveGlowingEntities || !StardustBoost.enabled);
	}

	@ModifyExpressionValue(method = "doEntityOutline", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;shouldShowEntityOutlines()Z"))
	private boolean stardust$blendOnlyIfDrawn(boolean show) {
		return show && stardust$outlineDrawn;
	}

	@Inject(method = "destroyBlockProgress", at = @At("HEAD"))
	private void stardust$cracked(int id, net.minecraft.core.BlockPos pos, int progress, CallbackInfo ci) {
		if (progress >= 0 && progress < 10) br.com.teamstardust.boost.StaticModels.cracked(pos);
	}
}
