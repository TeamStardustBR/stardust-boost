package br.com.teamstardust.boost.mixin;

import br.com.teamstardust.boost.EntityVertices;
import br.com.teamstardust.boost.StardustBoost;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(BufferBuilder.class)
abstract class BufferBuilderMixin implements VertexConsumer, EntityVertices.Batch {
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
	public long stardust$reserve(VertexFormat expected, int count) {
		// no limite de vértices o jogo lança o erro dele
		if (format != expected || mode == VertexFormat.Mode.LINES || count == 0 || count > 16777215 - vertices) return -1;
		ensureBuilding();
		endLastVertex();
		vertices += count;
		long address = buffer.reserve(count * format.getVertexSize());
		vertexPointer = address + (count - 1) * (long) format.getVertexSize();
		return address;
	}

	/** Substitui o default da interface, que os itens chamam por face; blocos e outros formatos seguem o jogo. */
	@Override
	public void putBakedQuad(PoseStack.Pose pose, BakedQuad quad, QuadInstance instance) {
		// só a classe exata: quem estende BufferBuilder pode querer ver cada vértice
		if (StardustBoost.enabled && StardustBoost.items && ((Object) this).getClass() == BufferBuilder.class && EntityVertices.supported()) {
			long address = stardust$reserve(DefaultVertexFormat.ENTITY, 4);
			if (address != -1) {
				EntityVertices.write(address, quad, instance, pose);
				return;
			}
		}
		VertexConsumer.super.putBakedQuad(pose, quad, instance);
	}
}
