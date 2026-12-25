package br.com.teamstardust.boost.pack;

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
import java.util.Map;
import java.util.function.Supplier;
import com.mojang.blaze3d.pipeline.RenderTarget;

/** Um passe do jogo desviado para os alvos do pacote, com o programa dele trocado pelo do pacote. */
final class PackPass implements RenderPassBackend {
	private final RenderPassBackend pass;
	private final PackRuntime runtime;
	private final RenderTarget main;
	private final Map<String, PackRuntime.Bound> bound = new HashMap<>();
	private PackRuntime.Variant variant;
	private boolean skip, dirty;

	PackPass(RenderPassBackend pass, PackRuntime runtime, RenderTarget main) {
		this.pass = pass;
		this.runtime = runtime;
		this.main = main;
	}

	@Override
	public void setPipeline(RenderPipeline pipeline) {
		PackRuntime.Draw draw = runtime.draw(pipeline);
		skip = draw.skip();
		variant = draw.variant();
		if (skip) return;
		pass.setPipeline(variant == null ? pipeline : variant.pipeline);
		runtime.backend.writes(runtime.attachments(), variant == null ? 1 : variant.writes);
		if (variant != null && variant.block != null) pass.setUniform("stardust_Uniforms", variant.block);
		dirty = variant != null;
	}

	@Override
	public void bindTexture(String name, GpuTextureView view, GpuSampler sampler) {
		if (name.startsWith("Sampler") && view != null) {
			bound.put(name, new PackRuntime.Bound(view, sampler));
			dirty = variant != null;
		}
		pass.bindTexture(name, view, sampler);
	}

	private boolean ready() {
		if (skip) return false;
		if (dirty) {
			variant.samplers.forEach((name, shadow) -> runtime.bind(pass, variant, name, shadow, bound, main));
			dirty = false;
		}
		return true;
	}

	@Override
	public void drawIndexed(int baseVertex, int firstIndex, int indexCount, int instanceCount) {
		if (ready()) pass.drawIndexed(baseVertex, firstIndex, indexCount, instanceCount);
	}

	@Override
	public <T> void drawMultipleIndexed(Collection<RenderPass.Draw<T>> draws, GpuBuffer indexBuffer, VertexFormat.IndexType indexType,
			Collection<String> dynamicUniforms, T argument) {
		if (ready()) pass.drawMultipleIndexed(draws, indexBuffer, indexType, dynamicUniforms, argument);
	}

	@Override
	public void draw(int first, int count) {
		if (ready()) pass.draw(first, count);
	}

	@Override
	public void pushDebugGroup(Supplier<String> name) {
		pass.pushDebugGroup(name);
	}

	@Override
	public void popDebugGroup() {
		pass.popDebugGroup();
	}

	@Override
	public void setUniform(String name, GpuBuffer buffer) {
		pass.setUniform(name, buffer);
	}

	@Override
	public void setUniform(String name, GpuBufferSlice slice) {
		pass.setUniform(name, slice);
	}

	@Override
	public void enableScissor(int x, int y, int width, int height) {
		pass.enableScissor(x, y, width, height);
	}

	@Override
	public void disableScissor() {
		pass.disableScissor();
	}

	@Override
	public void setVertexBuffer(int index, GpuBuffer buffer) {
		pass.setVertexBuffer(index, buffer);
	}

	@Override
	public void setIndexBuffer(GpuBuffer buffer, VertexFormat.IndexType type) {
		pass.setIndexBuffer(buffer, type);
	}

	@Override
	public void close() {
		pass.close();
	}

	@Override
	public boolean isClosed() {
		return pass.isClosed();
	}
}
