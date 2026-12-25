package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.TerrainRenderer;
import br.com.teamstardust.boost.pack.Shaders;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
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

	@Inject(method = "renderGroup", at = @At("HEAD"))
	private void stardust$deferred(CallbackInfo ci, @Local(argsOnly = true) ChunkSectionLayerGroup group) {
		if (group == ChunkSectionLayerGroup.TRANSLUCENT) Shaders.beforeTranslucent();
	}

	@Inject(method = "renderGroup", at = @At("HEAD"), cancellable = true)
	private void stardust$terrain(ChunkSectionLayerGroup group, GpuSampler sampler, CallbackInfo ci) {
		if (TerrainRenderer.owns((ChunkSectionsToRender) (Object) this)) {
			TerrainRenderer.render(group, textureView, sampler);
			ci.cancel();
		}
	}
}
