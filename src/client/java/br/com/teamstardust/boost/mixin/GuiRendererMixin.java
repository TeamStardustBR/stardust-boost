package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.HudCache;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.MappableRingBuffer;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adia a limpeza que o jogo faz no fim de {@code render} para o começo da próxima montagem.
 * Assim os draws seguem válidos entre quadros, e a fence dos buffers só é criada após o último uso.
 */
@Mixin(GuiRenderer.class)
abstract class GuiRendererMixin {
	@Shadow @Final private List<?> draws;
	@Shadow @Final private Map<VertexFormat, MappableRingBuffer> vertexBuffers;
	@Shadow private int firstDrawIndexAfterBlur;

	@Shadow
	protected abstract void draw(GpuBufferSlice fogBuffer);

	@Inject(method = "render", at = @At("HEAD"), cancellable = true)
	private void stardust$redrawOrRelease(GpuBufferSlice fogBuffer, CallbackInfo ci) {
		if (HudCache.reusing()) {
			draw(fogBuffer);
			ci.cancel();
			return;
		}
		vertexBuffers.values().forEach(MappableRingBuffer::rotate);
		draws.clear();
		firstDrawIndexAfterBlur = Integer.MAX_VALUE;
	}

	@WrapWithCondition(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/MappableRingBuffer;rotate()V"))
	private boolean stardust$deferRotate(MappableRingBuffer buffer) {
		return false;
	}

	@WrapWithCondition(method = "render", at = @At(value = "INVOKE", target = "Ljava/util/List;clear()V", ordinal = 0))
	private boolean stardust$keepDraws(List<?> list) {
		return false;
	}

	@WrapWithCondition(method = "render", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD, target = "Lnet/minecraft/client/gui/render/GuiRenderer;firstDrawIndexAfterBlur:I"))
	private boolean stardust$keepBlurIndex(GuiRenderer self, int value) {
		return false;
	}

	@Inject(method = "endFrame", at = @At("HEAD"), cancellable = true)
	private void stardust$keepItemAtlas(CallbackInfo ci) {
		if (HudCache.reusing()) ci.cancel();
	}
}
