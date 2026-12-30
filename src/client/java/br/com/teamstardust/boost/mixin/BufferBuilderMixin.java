package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.EntityVertices;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(BufferBuilder.class)
abstract class BufferBuilderMixin implements EntityVertices.Batch {
	@Shadow @Final private ByteBufferBuilder buffer;
	@Shadow private long vertexPointer;
	@Shadow private int vertices;
	@Shadow @Final private VertexFormat format;
	@Shadow @Final private VertexFormat.Mode mode;

	@Shadow
	private void ensureBuilding() {}

	@Shadow
	private void endLastVertex() {}

	/** O beginVertex do jogo, uma vez por lote; elementsToFill fica 0, como no addVertex rápido. */
	@Override
	public long stardust$reserve(int count) {
		// no limite de vértices o jogo lança o erro dele
		if (format != DefaultVertexFormat.ENTITY || mode == VertexFormat.Mode.LINES || count == 0 || count > 16777215 - vertices) return -1;
		ensureBuilding();
		endLastVertex();
		vertices += count;
		long address = buffer.reserve(count * EntityVertices.STRIDE);
		vertexPointer = address + (count - 1) * (long) EntityVertices.STRIDE;
		return address;
	}
}
