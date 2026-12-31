package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.FloatingTexts;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.feature.TextFeatureRenderer;
import net.minecraft.util.FormattedCharSequence;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Textos flutuantes sem contorno saem dos vértices prontos; se outro mod mudar a chamada, fica a dele. */
@Mixin(TextFeatureRenderer.class)
abstract class TextFeatureRendererMixin {
	@WrapOperation(method = "renderTranslucent", require = 0, at = @At(value = "INVOKE",
		target = "Lnet/minecraft/client/gui/Font;drawInBatch(Lnet/minecraft/util/FormattedCharSequence;FFIZLorg/joml/Matrix4fc;Lnet/minecraft/client/renderer/MultiBufferSource;Lnet/minecraft/client/gui/Font$DisplayMode;II)V"))
	private void stardust$draw(Font font, FormattedCharSequence text, float x, float y, int color, boolean shadow, Matrix4fc pose,
			MultiBufferSource buffers, Font.DisplayMode mode, int background, int light, Operation<Void> original) {
		if (!FloatingTexts.draw(font, text, x, y, color, shadow, pose, buffers, mode, background, light)) original.call(font, text, x, y, color, shadow, pose, buffers, mode, background, light);
	}
}
