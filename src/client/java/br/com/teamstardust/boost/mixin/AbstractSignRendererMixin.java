package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StaticModels;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.Model;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.AbstractSignRenderer;
import net.minecraft.client.renderer.blockentity.state.SignRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.world.level.block.state.properties.WoodType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(AbstractSignRenderer.class)
abstract class AbstractSignRendererMixin {
	@WrapOperation(method = "submitSignWithText", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/renderer/blockentity/AbstractSignRenderer;submitSign(Lcom/mojang/blaze3d/vertex/PoseStack;ILnet/minecraft/world/level/block/state/properties/WoodType;Lnet/minecraft/client/model/Model$Simple;Lnet/minecraft/client/renderer/feature/ModelFeatureRenderer$CrumblingOverlay;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V"))
	private void stardust$textOnly(AbstractSignRenderer<?> renderer, PoseStack pose, int light, WoodType wood, Model.Simple model,
			ModelFeatureRenderer.CrumblingOverlay breakProgress, SubmitNodeCollector collector, Operation<Void> original,
			@Local(argsOnly = true) SignRenderState state) {
		if (!((StaticModels.SignState) state).stardust$baked()) original.call(renderer, pose, light, wood, model, breakProgress, collector);
	}
}
