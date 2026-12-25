package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.pack.Shaders;
import br.com.teamstardust.boost.pack.TerrainFormat;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Com um pacote configurado, os vértices de terreno ficam em posições múltiplas dos dois tamanhos de vértice. */
@Mixin(SectionRenderDispatcher.class)
abstract class SectionRenderDispatcherMixin {
	@ModifyArg(method = "lambda$new$0", at = @At(value = "INVOKE",
			target = "Lcom/mojang/blaze3d/vertex/UberGpuBuffer;<init>(Ljava/lang/String;IIILcom/mojang/blaze3d/systems/GpuDevice;ILcom/mojang/blaze3d/GraphicsWorkarounds;)V",
			ordinal = 0), index = 3)
	private static int stardust$align(int alignment) {
		return Shaders.configuredPack() ? TerrainFormat.ALIGNMENT : alignment;
	}
}
