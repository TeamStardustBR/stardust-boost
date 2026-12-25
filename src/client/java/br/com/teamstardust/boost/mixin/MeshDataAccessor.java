package br.com.teamstardust.boost.mixin;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Troca os vértices de uma malha pelos do formato estendido dos shader packs. */
@Mixin(MeshData.class)
public interface MeshDataAccessor {
	@Accessor("vertexBuffer")
	ByteBufferBuilder.Result stardust$vertexResult();

	@Mutable
	@Accessor("vertexBuffer")
	void stardust$vertexResult(ByteBufferBuilder.Result result);

	@Mutable
	@Accessor("drawState")
	void stardust$drawState(MeshData.DrawState state);
}
