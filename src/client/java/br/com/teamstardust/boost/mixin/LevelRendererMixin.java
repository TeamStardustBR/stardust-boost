package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.EntityCulling;
import br.com.teamstardust.boost.StardustBoost;
import br.com.teamstardust.boost.TerrainRenderer;
import br.com.teamstardust.boost.pack.Shaders;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.PostChain;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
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
		if (progress >= 0 && progress < 10) br.com.teamstardust.boost.Chests.cracked(pos);
	}
}
