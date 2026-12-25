package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.vulkan.KHRPushDescriptor.vkCmdPushDescriptorSetKHR;
import static org.lwjgl.vulkan.VK13.*;

import br.com.teamstardust.boost.TerrainBatch;
import br.com.teamstardust.boost.TerrainRenderer;
import br.com.teamstardust.boost.pack.Shaders;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderPassBackend;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Supplier;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

/** Guarda o estado pedido pelo jogo e só grava no comando o que mudou desde o último desenho. */
final class VulkanRenderPass implements RenderPassBackend {
	private record Texture(VulkanTextureView view, VulkanSampler sampler) {}

	private final VulkanDevice device;
	private final VulkanEncoder encoder;
	final VkCommandBuffer cmd;
	private final int[] formats;
	/** Identifica o conjunto de anexos nas variantes do pipeline. */
	private final int formatsId;
	private final int width, height;
	/** Ids dos conjuntos com vários anexos; acima de qualquer VkFormat usado. */
	private static final HashMap<String, Integer> SETS = new HashMap<>();
	private final boolean hasDepth;
	int span;
	String label;

	private final HashMap<String, GpuBufferSlice> uniforms = new HashMap<>();
	private final HashMap<String, Texture> textures = new HashMap<>();
	private VulkanPipeline pipeline;
	private long boundPipeline, boundLayout;
	/** Um bit por binding do pipeline atual que precisa ser reenviado. */
	private long dirty = -1;
	private VulkanBuffer vertexBuffer, indexBuffer, boundVertex, boundIndex;
	private VertexFormat.IndexType indexType = VertexFormat.IndexType.INT, boundIndexType;
	private boolean scissorDirty = true, closed;
	private int scissorX, scissorY, scissorWidth, scissorHeight;

	VulkanRenderPass(VulkanDevice device, VulkanEncoder encoder, VkCommandBuffer cmd, VulkanTexture[] colors, VulkanTexture depth, int width, int height) {
		this.device = device;
		this.encoder = encoder;
		this.cmd = cmd;
		this.formats = new int[colors.length];
		for (int i = 0; i < colors.length; i++) formats[i] = colors[i].vkFormat;
		this.formatsId = formats.length == 1 ? formats[0]
			: SETS.computeIfAbsent(java.util.Arrays.toString(formats), k -> 1000 + SETS.size());
		this.hasDepth = depth != null;
		this.width = width;
		this.height = height;
		disableScissor();
	}

	@Override
	public void pushDebugGroup(Supplier<String> label) {}

	@Override
	public void popDebugGroup() {}

	@Override
	public void setPipeline(RenderPipeline info) {
		if (pipeline != null && pipeline.info == info) return;
		pipeline = device.pipeline(info);
		dirty = -1;
	}

	@Override
	public void bindTexture(String name, GpuTextureView view, GpuSampler sampler) {
		if (sampler == null) textures.remove(name);
		else textures.put(name, new Texture((VulkanTextureView) view, (VulkanSampler) sampler));
		markDirty(name);
	}

	@Override
	public void setUniform(String name, GpuBuffer value) {
		setUniform(name, value.slice());
	}

	@Override
	public void setUniform(String name, GpuBufferSlice value) {
		uniforms.put(name, value);
		markDirty(name);
	}

	private void markDirty(String name) {
		if (pipeline == null || !pipeline.isValid()) return; // setPipeline marca tudo
		int binding = pipeline.binding(name);
		if (binding >= 0) dirty |= 1L << binding;
	}

	@Override
	public void enableScissor(int x, int y, int width, int height) {
		scissorX = x;
		scissorY = y;
		scissorWidth = width;
		scissorHeight = height;
		scissorDirty = true;
	}

	@Override
	public void disableScissor() {
		enableScissor(0, 0, width, height);
	}

	@Override
	public void setVertexBuffer(int slot, GpuBuffer buffer) {
		if (slot != 0) throw new IllegalArgumentException("Vertex buffer slot is out of range: " + slot);
		vertexBuffer = (VulkanBuffer) buffer;
	}

	@Override
	public void setIndexBuffer(GpuBuffer buffer, VertexFormat.IndexType type) {
		indexBuffer = (VulkanBuffer) buffer;
		indexType = type;
	}

	/** @return false se o desenho deve ser ignorado, como o OpenGL do jogo faz sem pipeline válido */
	private boolean setup() {
		if (pipeline == null || !pipeline.isValid()) return false;
		long handle = pipeline.variant(formatsId, formats, formats.length == 1 ? 1 : Shaders.writes(pipeline.info), hasDepth);
		if (handle != boundPipeline) {
			vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, handle);
			boundPipeline = handle;
			if (pipeline.layout() != boundLayout) {
				boundLayout = pipeline.layout();
				dirty = -1;
			}
		}
		if (dirty != 0) {
			push(dirty);
			dirty = 0;
		}
		if (scissorDirty) {
			// mesmas coordenadas do OpenGL: y=0 é a linha 0 da imagem
			int x = Math.max(scissorX, 0), y = Math.max(scissorY, 0);
			try (MemoryStack stack = MemoryStack.stackPush()) {
				var rect = VkRect2D.calloc(1, stack);
				rect.offset().set(x, y);
				rect.extent().set(Math.max(0, Math.min(scissorX + scissorWidth, width) - x), Math.max(0, Math.min(scissorY + scissorHeight, height) - y));
				vkCmdSetScissor(cmd, 0, rect);
			}
			scissorDirty = false;
		}
		return true;
	}

	private void push(long mask) {
		List<ShaderRewriter.Binding> bindings = pipeline.bindings();
		int count = 0;
		for (int i = 0; i < bindings.size(); i++) if ((mask >> i & 1) != 0) count++;
		if (count == 0) return;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var writes = VkWriteDescriptorSet.calloc(count, stack);
			int w = 0;
			for (int i = 0; i < bindings.size(); i++) {
				if ((mask >> i & 1) == 0) continue;
				var binding = bindings.get(i);
				var write = writes.get(w++).sType$Default().dstBinding(i).descriptorCount(1).descriptorType(VulkanPipeline.descriptorType(binding.kind()));
				switch (binding.kind()) {
					case UNIFORM_BUFFER -> {
						// bloco declarado e não fornecido lê zeros
						GpuBufferSlice slice = uniforms.getOrDefault(binding.name(), device.zeroUniform);
						write.pBufferInfo(VkDescriptorBufferInfo.calloc(1, stack)
							.buffer(((VulkanBuffer) slice.buffer()).handle).offset(slice.offset()).range(slice.length()));
					}
					case TEXEL_BUFFER -> {
						GpuBufferSlice slice = uniforms.getOrDefault(binding.name(), device.zeroUniform);
						write.pTexelBufferView(stack.longs(((VulkanBuffer) slice.buffer()).view(pipeline.texelFormat(binding.name()))));
					}
					case SAMPLER -> {
						Texture texture = textures.get(binding.name());
						write.pImageInfo(VkDescriptorImageInfo.calloc(1, stack)
							.imageView(texture == null ? device.missingTexture.handle : texture.view.handle)
							.sampler(texture == null ? device.missingSampler.handle : texture.sampler.handle)
							.imageLayout(VK_IMAGE_LAYOUT_GENERAL));
					}
				}
			}
			vkCmdPushDescriptorSetKHR(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline.layout(), 0, writes);
		}
	}

	private boolean bindVertices() {
		if (!pipeline.hasVertices()) return true;
		if (vertexBuffer == null || vertexBuffer.isClosed()) return false;
		if (vertexBuffer != boundVertex) {
			bindVertex(0, vertexBuffer);
			boundVertex = vertexBuffer;
		}
		return true;
	}

	private void bindVertex(int binding, VulkanBuffer buffer) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			vkCmdBindVertexBuffers(cmd, binding, stack.longs(buffer.handle), stack.longs(0));
		}
	}

	private void bindIndices(VulkanBuffer buffer, VertexFormat.IndexType type) {
		if (buffer != boundIndex || type != boundIndexType) {
			vkCmdBindIndexBuffer(cmd, buffer.handle, 0, Vk.indexType(type));
			boundIndex = buffer;
			boundIndexType = type;
		}
	}

	private void indexed(int baseVertex, int firstIndex, int indexCount, int instanceCount) {
		if (indexBuffer == null || indexBuffer.isClosed() || !bindVertices()) return;
		bindIndices(indexBuffer, indexType);
		vkCmdDrawIndexed(cmd, indexCount, instanceCount, firstIndex, baseVertex, 0);
	}

	@Override
	public void drawIndexed(int baseVertex, int firstIndex, int indexCount, int instanceCount) {
		if (setup()) indexed(baseVertex, firstIndex, indexCount, Math.max(instanceCount, 1));
	}

	@Override
	public <T> void drawMultipleIndexed(Collection<RenderPass.Draw<T>> draws, GpuBuffer defaultIndexBuffer,
			VertexFormat.IndexType defaultIndexType, Collection<String> dynamicUniforms, T uniformArgument) {
		if (!setup()) return;
		if ((Object) draws instanceof TerrainBatch batch) {
			terrain(batch, defaultIndexBuffer, defaultIndexType);
			return;
		}
		if (defaultIndexType == null) defaultIndexType = VertexFormat.IndexType.SHORT;
		RenderPass.UniformUploader uploader = this::setUniform;
		for (var draw : draws) {
			setIndexBuffer(draw.indexBuffer() == null ? defaultIndexBuffer : draw.indexBuffer(),
				draw.indexType() == null ? defaultIndexType : draw.indexType());
			setVertexBuffer(draw.slot(), draw.vertexBuffer());
			BiConsumer<T, RenderPass.UniformUploader> consumer = draw.uniformUploaderConsumer();
			if (consumer != null) {
				consumer.accept(uniformArgument, uploader);
				if (dirty != 0) {
					push(dirty);
					dirty = 0;
				}
			}
			indexed(draw.baseVertex(), draw.firstIndex(), draw.indexCount(), 1);
		}
	}

	/** O mesmo desenho indireto do caminho OpenGL: um comando por lote. */
	private void terrain(TerrainBatch batch, GpuBuffer quadIndices, VertexFormat.IndexType quadType) {
		if (batch.boxes()) {
			VulkanHills.current().boxes(cmd, formats[0]);
			boundPipeline = boundLayout = 0;
			dirty = -1;
			return;
		}
		bindVertex(1, (VulkanBuffer) TerrainRenderer.sectionBuffer());
		long commands = ((VulkanBuffer) TerrainRenderer.commandBuffer()).handle;
		for (int r = 0; r < batch.runCount(); r++) {
			var run = batch.run(r);
			setVertexBuffer(0, run.vertexBuffer());
			bindVertices();
			bindIndices((VulkanBuffer) (run.indexBuffer() == null ? quadIndices : run.indexBuffer()), run.indexType() == null ? quadType : run.indexType());
			vkCmdDrawIndexedIndirect(cmd, commands, run.offset(), run.size(), TerrainBatch.COMMAND_BYTES);
		}
		TerrainRenderer.countDraws(batch);
	}

	@Override
	public void draw(int firstVertex, int vertexCount) {
		if (setup() && bindVertices()) vkCmdDraw(cmd, vertexCount, 1, firstVertex, 0);
	}

	@Override
	public void close() {
		if (!closed) {
			closed = true;
			encoder.finishRenderPass(this);
		}
	}

	@Override
	public boolean isClosed() {
		return closed;
	}
}
