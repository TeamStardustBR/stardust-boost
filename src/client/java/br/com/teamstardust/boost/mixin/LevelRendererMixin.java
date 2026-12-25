package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.StardustBoost;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/** Sem entidades brilhando, não limpa nem mistura em tela cheia o alvo (vazio) de contornos. */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	@Shadow @Final private LevelRenderState levelRenderState;
	@Unique private boolean stardust$outlineDrawn;

	@ModifyExpressionValue(method = "lambda$addMainPass$0", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;shouldShowEntityOutlines()Z"))
	private boolean stardust$clearOnlyIfGlowing(boolean show) {
		// guardado aqui porque o estado é zerado antes de doEntityOutline
		return stardust$outlineDrawn = show && (levelRenderState.haveGlowingEntities || !StardustBoost.enabled);
	}

	@ModifyExpressionValue(method = "doEntityOutline", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;shouldShowEntityOutlines()Z"))
	private boolean stardust$blendOnlyIfDrawn(boolean show) {
		return show && stardust$outlineDrawn;
	}
}
