package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.Animations;
import br.com.teamstardust.boost.CachedMesh;
import br.com.teamstardust.boost.FaceGroups;
import br.com.teamstardust.boost.SignTexts;
import br.com.teamstardust.boost.StaticModels;
import br.com.teamstardust.boost.TerrainRenderer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import net.minecraft.world.level.block.entity.BlockEntity;
import java.util.Set;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(CompiledSectionMesh.class)
abstract class CompiledSectionMeshMixin implements CachedMesh, StaticModels.SignMesh {
	@Unique private TerrainRenderer.Geometry stardust$geometry;
	@Unique private final FaceGroups[] stardust$faces = new FaceGroups[ChunkSectionLayer.values().length];

	@Unique private float[] stardust$bounds;
	@Unique private Set<BlockEntity> stardust$signs;
	@Unique private SignTexts.Texts stardust$texts;

	@Unique private Animations.Usage[] stardust$animated;

	/** Roda na thread que montou a malha, antes do envio à GPU. */
	@Inject(method = "<init>", at = @At("RETURN"))
	private void stardust$sortFaces(TranslucencyPointOfView pointOfView, SectionCompiler.Results results, CallbackInfo ci) {
		stardust$signs = ((StaticModels.SignMesh) (Object) results).stardust$signs();
		var texts = ((StaticModels.SignResults) (Object) results).stardust$texts();
		if (texts != null) stardust$texts = new SignTexts.Texts(texts);
		results.renderedLayers.forEach((layer, mesh) -> {
			var state = mesh.drawState();
			stardust$animated = Animations.find(stardust$animated, mesh.vertexBuffer(), state.format().getVertexSize(),
				state.format().getOffset(VertexFormatElement.UV0), state.vertexCount());
			stardust$bounds = FaceGroups.bounds(stardust$bounds, mesh.vertexBuffer(), state.format().getVertexSize(), state.vertexCount());
			if (mesh.indexBuffer() == null && state.mode() == VertexFormat.Mode.QUADS) {
				stardust$faces[layer.ordinal()] = FaceGroups.sort(mesh.vertexBuffer(), state.format().getVertexSize(), state.vertexCount() / 4);
			}
		});
	}

	@Override
	public Animations.Usage[] stardust$animated() {
		return stardust$animated;
	}

	@Override
	public Set<BlockEntity> stardust$signs() {
		return stardust$signs;
	}

	@Override
	public void stardust$signs(Set<BlockEntity> signs) {
		stardust$signs = signs;
	}

	@Override
	public SignTexts.Texts stardust$signTexts() {
		return stardust$texts;
	}

	@Override
	public FaceGroups[] stardust$faces() {
		return stardust$faces;
	}

	@Override
	public float[] stardust$bounds() {
		return stardust$bounds;
	}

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
		if (stardust$texts != null) stardust$texts.close();
	}
}
