package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.TerrainRenderer;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChunkSectionsToRender.class)
abstract class ChunkSectionsToRenderMixin {
	@Shadow @Final private GpuTextureView textureView;

	@Inject(method = "renderGroup", at = @At("HEAD"), cancellable = true)
	private void stardust$terrain(ChunkSectionLayerGroup group, GpuSampler sampler, CallbackInfo ci) {
		if (TerrainRenderer.owns((ChunkSectionsToRender) (Object) this)) {
			TerrainRenderer.render(group, textureView, sampler);
			ci.cancel();
		}
	}
}
