package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.util.vma.Vma.*;
import static org.lwjgl.vulkan.VK13.*;

import com.mojang.blaze3d.buffers.GpuBuffer;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkBufferViewCreateInfo;

final class VulkanBuffer extends GpuBuffer {
	private final VulkanDevice device;
	final long handle, allocation;
	/** Nulo nos buffers que ficam só na memória da placa. */
	final ByteBuffer mapped;
	private Int2LongOpenHashMap views;
	private boolean closed;

	VulkanBuffer(VulkanDevice device, int usage, long size, long handle, long allocation, ByteBuffer mapped) {
		super(usage, size);
		this.device = device;
		this.handle = handle;
		this.allocation = allocation;
		this.mapped = mapped;
	}

	/** Para texel buffers, que cobrem o buffer inteiro. */
	long view(int format) {
		if (views == null) views = new Int2LongOpenHashMap();
		long view = views.get(format);
		if (view == 0) {
			try (MemoryStack stack = MemoryStack.stackPush()) {
				var info = VkBufferViewCreateInfo.calloc(stack).sType$Default().buffer(handle).format(format).range(VK_WHOLE_SIZE);
				var out = stack.mallocLong(1);
				Vk.check(vkCreateBufferView(device.handle, info, null, out), "vkCreateBufferView");
				views.put(format, view = out.get(0));
			}
		}
		return view;
	}

	MappedView map(long offset, long length, boolean read, boolean write) {
		if (mapped == null) throw new IllegalStateException("Buffer is not mappable");
		if (read) vmaInvalidateAllocation(device.allocator, allocation, offset, length);
		ByteBuffer data = MemoryUtil.memSlice(mapped, Math.toIntExact(offset), Math.toIntExact(length));
		return new MappedView() {
			private boolean done;

			@Override
			public ByteBuffer data() {
				return data;
			}

			@Override
			public void close() {
				// sem efeito em memória coerente
				if (!done && write && !closed) vmaFlushAllocation(device.allocator, allocation, offset, length);
				done = true;
			}
		};
	}

	@Override
	public boolean isClosed() {
		return closed;
	}

	@Override
	public void close() {
		if (closed || device.closed) return;
		closed = true;
		device.live.remove(this);
		device.encoder.defer(this::destroy);
	}

	void destroy() {
		if (views != null) for (long view : views.values()) vkDestroyBufferView(device.handle, view, null);
		vmaDestroyBuffer(device.allocator, handle, allocation);
	}
}
