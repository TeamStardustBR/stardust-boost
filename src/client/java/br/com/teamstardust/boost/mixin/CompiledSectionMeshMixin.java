package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.CachedMesh;
import br.com.teamstardust.boost.TerrainRenderer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CompiledSectionMesh.class)
abstract class CompiledSectionMeshMixin implements CachedMesh {
	@Unique private TerrainRenderer.Geometry stardust$geometry;

	@Override
	public TerrainRenderer.Geometry stardust$geometry() {
		return stardust$geometry;
	}

	@Override
	public void stardust$geometry(TerrainRenderer.Geometry geometry) {
		stardust$geometry = geometry;
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void stardust$forget(CallbackInfo ci) {
		stardust$geometry = null;
	}
}
