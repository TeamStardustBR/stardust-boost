package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.pack.Shaders;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.systems.RenderPassBackend;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.function.Supplier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Com shader pack, os passes do mundo no alvo principal vão para os alvos do pacote. */
@Mixin(CommandEncoder.class)
abstract class CommandEncoderMixin {
	@WrapOperation(method = "createRenderPass(Ljava/util/function/Supplier;Lcom/mojang/blaze3d/textures/GpuTextureView;Ljava/util/OptionalInt;Lcom/mojang/blaze3d/textures/GpuTextureView;Ljava/util/OptionalDouble;)Lcom/mojang/blaze3d/systems/RenderPass;",
			at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/CommandEncoderBackend;createRenderPass(Ljava/util/function/Supplier;Lcom/mojang/blaze3d/textures/GpuTextureView;Ljava/util/OptionalInt;Lcom/mojang/blaze3d/textures/GpuTextureView;Ljava/util/OptionalDouble;)Lcom/mojang/blaze3d/systems/RenderPassBackend;"))
	private RenderPassBackend stardust$redirect(CommandEncoderBackend backend, Supplier<String> label, GpuTextureView color, OptionalInt clearColor,
			GpuTextureView depth, OptionalDouble clearDepth, Operation<RenderPassBackend> original) {
		RenderPassBackend pack = Shaders.redirect(backend, label, color, depth, clearDepth);
		return pack != null ? pack : original.call(backend, label, color, clearColor, depth, clearDepth);
	}
}
