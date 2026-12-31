package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.Animations;
import br.com.teamstardust.boost.GraphicsScreen;
import br.com.teamstardust.boost.HudCache;
import br.com.teamstardust.boost.StardustBoost;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.textures.GpuTexture;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
	@Shadow @Final private Minecraft minecraft;

	@Inject(method = "extractGui", at = @At("HEAD"), cancellable = true)
	private void stardust$reuseHud(DeltaTracker delta, boolean inLevel, boolean resourcesLoaded, CallbackInfo ci) {
		if (HudCache.beginFrame(minecraft, inLevel)) ci.cancel();
	}

	@Inject(method = "render", at = @At("HEAD"))
	private void stardust$animations(DeltaTracker delta, boolean advanceGameTime, CallbackInfo ci) {
		Animations.flush();
	}

	/** Com um mundo na tela, o LevelRenderer limpa este mesmo alvo de novo antes de desenhar. */
	@WrapWithCondition(method = "render", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/CommandEncoder;clearColorAndDepthTextures(Lcom/mojang/blaze3d/textures/GpuTexture;ILcom/mojang/blaze3d/textures/GpuTexture;D)V"))
	private boolean stardust$skipDoubleClear(CommandEncoder encoder, GpuTexture color, int argb, GpuTexture depth, double depthValue, DeltaTracker delta, boolean advanceGameTime) {
		return !(StardustBoost.enabled && advanceGameTime && minecraft.level != null && minecraft.isGameLoadFinished());
	}

	/** A tela de gráficos cobre a janela toda: chat e barra de itens por trás embaralhariam o texto. */
	@WrapWithCondition(method = "extractGui", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/Gui;extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/DeltaTracker;)V"))
	private boolean stardust$hideHud(Gui gui, GuiGraphicsExtractor graphics, DeltaTracker delta) {
		return !(minecraft.screen instanceof GraphicsScreen);
	}
}
