package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.util.vma.Vma.*;
import static org.lwjgl.vulkan.KHRSurface.vkDestroySurfaceKHR;
import static org.lwjgl.vulkan.VK13.*;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.pipeline.CompiledRenderPipeline;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.preprocessor.GlslPreprocessor;
import com.mojang.blaze3d.shaders.ShaderSource;
import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.systems.GpuDeviceBackend;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.textures.TextureFormat;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.ShaderDefines;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.vma.VmaAllocationCreateInfo;
import org.lwjgl.util.vma.VmaAllocationInfo;
import org.lwjgl.util.vma.VmaAllocatorCreateInfo;
import org.lwjgl.util.vma.VmaVulkanFunctions;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkPipelineCacheCreateInfo;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;
import org.lwjgl.vulkan.VkSemaphoreTypeCreateInfo;
import org.lwjgl.vulkan.VkSemaphoreWaitInfo;

final class VulkanDevice implements GpuDeviceBackend {
	/** O único; para o que é criado fora das interfaces do jogo. */
	static VulkanDevice current;

	private static final int BUFFER_USAGE = VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT
		| VK_BUFFER_USAGE_VERTEX_BUFFER_BIT | VK_BUFFER_USAGE_INDEX_BUFFER_BIT | VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT
		| VK_BUFFER_USAGE_UNIFORM_TEXEL_BUFFER_BIT | VK_BUFFER_USAGE_INDIRECT_BUFFER_BIT | VK_BUFFER_USAGE_STORAGE_BUFFER_BIT;

	final VkInstance instance;
	final VkPhysicalDevice physical;
	final VkDevice handle;
	final VkQueue queue;
	final int queueFamily;
	final long surface, allocator, timeline, pipelineCache;
	final float timestampPeriod;
	final boolean wireframe, fragmentStores;
	/** Criado no primeiro uso. */
	VulkanHills hills;
	final VulkanEncoder encoder;
	final Presenter presenter;
	final GpuProfiler profiler;
	/** Recursos ainda abertos, para liberar no fim o que o jogo não fechar. */
	final Set<Object> live = new HashSet<>();
	final GpuBufferSlice zeroUniform;
	final VulkanTextureView missingTexture;
	final VulkanSampler missingSampler;
	boolean vsync, closed;

	private final long window;
	private final ShaderSource defaultShaderSource;
	private final ExecutorService compilers = Executors.newFixedThreadPool(
		Math.clamp(Runtime.getRuntime().availableProcessors() - 2, 1, 6), task -> {
			Thread thread = new Thread(task, "Stardust shader compiler");
			thread.setDaemon(true);
			return thread;
		});
	private final Map<RenderPipeline, VulkanPipeline> pipelines = new IdentityHashMap<>();
	/** Como o cache de shaders do OpenGL: quem usa o mesmo shader não volta a pedir a fonte, que na abertura pode não existir ainda. */
	private final Map<ShaderKey, String> sources = new HashMap<>();
	/** Armado pela limpeza do cache, que o jogo faz antes de recompilar tudo na recarga. */
	private boolean prewarm;
	private final String vendor, renderer, version;
	private final int maxTextureSize, uniformAlignment, maxAnisotropy;
	private final List<String> extensions;

	VulkanDevice(VulkanBackend.Context context, long window, ShaderSource defaultShaderSource, Runnable onFirstPresent) {
		current = this;
		this.window = window;
		this.defaultShaderSource = defaultShaderSource;
		this.instance = context.instance();
		this.physical = context.physical();
		this.handle = context.device();
		this.queueFamily = context.queueFamily();
		this.surface = context.surface();
		this.wireframe = context.wireframe();
		this.fragmentStores = context.fragmentStores();
		VulkanHills.attach(this);
		this.extensions = context.extensions();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var pointer = stack.mallocPointer(1);
			vkGetDeviceQueue(handle, queueFamily, 0, pointer);
			queue = new VkQueue(pointer.get(0), handle);

			var properties = VkPhysicalDeviceProperties.calloc(stack);
			vkGetPhysicalDeviceProperties(physical, properties);
			var limits = properties.limits();
			renderer = properties.deviceNameString();
			vendor = switch (properties.vendorID()) {
				case 0x10DE -> "NVIDIA Corporation";
				case 0x1002 -> "AMD";
				case 0x8086 -> "Intel";
				case 0x106B -> "Apple";
				default -> "0x" + Integer.toHexString(properties.vendorID());
			};
			int api = properties.apiVersion(), driver = properties.driverVersion();
			version = VK_API_VERSION_MAJOR(api) + "." + VK_API_VERSION_MINOR(api) + "." + VK_API_VERSION_PATCH(api)
				+ " (driver " + Integer.toUnsignedString(driver) + ")";
			maxTextureSize = limits.maxImageDimension2D();
			uniformAlignment = (int) limits.minUniformBufferOffsetAlignment();
			maxAnisotropy = context.anisotropy() ? (int) limits.maxSamplerAnisotropy() : 1;
			timestampPeriod = limits.timestampPeriod();

			var functions = VmaVulkanFunctions.calloc(stack).set(instance, handle);
			var allocatorInfo = VmaAllocatorCreateInfo.calloc(stack).instance(instance).physicalDevice(physical).device(handle)
				.vulkanApiVersion(VK_API_VERSION_1_3).pVulkanFunctions(functions);
			Vk.check(vmaCreateAllocator(allocatorInfo, pointer), "vmaCreateAllocator");
			allocator = pointer.get(0);

			var out = stack.mallocLong(1);
			var type = VkSemaphoreTypeCreateInfo.calloc(stack).sType$Default().semaphoreType(VK_SEMAPHORE_TYPE_TIMELINE);
			Vk.check(vkCreateSemaphore(handle, VkSemaphoreCreateInfo.calloc(stack).sType$Default().pNext(type), null, out), "vkCreateSemaphore");
			timeline = out.get(0);
			Vk.check(vkCreatePipelineCache(handle, VkPipelineCacheCreateInfo.calloc(stack).sType$Default(), null, out), "vkCreatePipelineCache");
			pipelineCache = out.get(0);
		}
		profiler = Boolean.getBoolean("stardust.gpuprofile") ? new GpuProfiler(this) : null;
		encoder = new VulkanEncoder(this);
		presenter = new Presenter(this, onFirstPresent);
		ByteBuffer zeros = MemoryUtil.memCalloc(1 << 16);
		zeroUniform = createBuffer((Supplier<String>) null, GpuBuffer.USAGE_UNIFORM, zeros).slice();
		MemoryUtil.memFree(zeros);
		VulkanTexture missing = (VulkanTexture) createTexture("missing", GpuTexture.USAGE_TEXTURE_BINDING, TextureFormat.RGBA8, 1, 1, 1, 1);
		missingTexture = (VulkanTextureView) createTextureView(missing);
		missingSampler = (VulkanSampler) createSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.NEAREST, FilterMode.NEAREST, 1, OptionalDouble.of(0));
	}

	// ---- semáforo timeline (pode ser chamado das duas threads) ----

	long completed() {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var out = stack.mallocLong(1);
			Vk.check(vkGetSemaphoreCounterValue(handle, timeline, out), "vkGetSemaphoreCounterValue");
			return out.get(0);
		}
	}

	/** Espera em fatias, para uma falha da thread de envio virar erro em vez de travamento. */
	boolean waitFor(long value, long nanos) {
		if (value == 0) return true;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VkSemaphoreWaitInfo.calloc(stack).sType$Default().semaphoreCount(1).pSemaphores(stack.longs(timeline)).pValues(stack.longs(value));
			while (true) {
				long slice = Math.min(nanos, 100_000_000L);
				int result = vkWaitSemaphores(handle, info, slice);
				if (result == VK_SUCCESS) return true;
				if (result != VK_TIMEOUT) Vk.check(result, "vkWaitSemaphores");
				nanos -= slice;
				if (nanos <= 0) return false;
				presenter.checkError();
			}
		}
	}

	// ---- recursos ----

	@Override
	public CommandEncoderBackend createCommandEncoder() {
		return encoder;
	}

	@Override
	public GpuSampler createSampler(AddressMode addressModeU, AddressMode addressModeV, FilterMode minFilter, FilterMode magFilter,
			int maxAnisotropy, OptionalDouble maxLod) {
		return new VulkanSampler(this, addressModeU, addressModeV, minFilter, magFilter, maxAnisotropy, maxLod);
	}

	@Override
	public GpuTexture createTexture(Supplier<String> label, int usage, TextureFormat format, int width, int height, int depthOrLayers, int mipLevels) {
		return createTexture(label == null ? "" : label.get(), usage, format, width, height, depthOrLayers, mipLevels);
	}

	@Override
	public GpuTexture createTexture(String label, int usage, TextureFormat format, int width, int height, int depthOrLayers, int mipLevels) {
		return createTexture(label, usage, format, Vk.format(format), width, height, depthOrLayers, mipLevels);
	}

	GpuTexture createTexture(String label, int usage, TextureFormat format, int vkFormat, int width, int height, int depthOrLayers, int mipLevels) {
		int imageUsage = VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
		if ((usage & GpuTexture.USAGE_TEXTURE_BINDING) != 0) imageUsage |= VK_IMAGE_USAGE_SAMPLED_BIT;
		if ((usage & GpuTexture.USAGE_RENDER_ATTACHMENT) != 0) {
			imageUsage |= format.hasDepthAspect() ? VK_IMAGE_USAGE_DEPTH_STENCIL_ATTACHMENT_BIT : VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
		}
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VkImageCreateInfo.calloc(stack).sType$Default()
				.imageType(VK_IMAGE_TYPE_2D).format(vkFormat).mipLevels(mipLevels).arrayLayers(depthOrLayers)
				.samples(VK_SAMPLE_COUNT_1_BIT).tiling(VK_IMAGE_TILING_OPTIMAL).usage(imageUsage)
				.flags((usage & GpuTexture.USAGE_CUBEMAP_COMPATIBLE) != 0 ? VK_IMAGE_CREATE_CUBE_COMPATIBLE_BIT : 0);
			info.extent().set(width, height, 1);
			var allocation = VmaAllocationCreateInfo.calloc(stack).usage(VMA_MEMORY_USAGE_AUTO);
			var image = stack.mallocLong(1);
			var pointer = stack.mallocPointer(1);
			Vk.check(vmaCreateImage(allocator, info, allocation, image, pointer, null), "vmaCreateImage " + width + "x" + height);
			var texture = new VulkanTexture(this, usage, label == null ? "" : label, format, vkFormat, width, height, depthOrLayers, mipLevels, image.get(0), pointer.get(0));
			live.add(texture);
			encoder.initialize(texture);
			return texture;
		}
	}

	@Override
	public GpuTextureView createTextureView(GpuTexture texture) {
		return createTextureView(texture, 0, texture.getMipLevels());
	}

	@Override
	public GpuTextureView createTextureView(GpuTexture texture, int baseMipLevel, int mipLevels) {
		return new VulkanTextureView(this, (VulkanTexture) texture, baseMipLevel, mipLevels);
	}

	@Override
	public GpuBuffer createBuffer(Supplier<String> label, int usage, long size) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var info = VkBufferCreateInfo.calloc(stack).sType$Default().size(size).usage(BUFFER_USAGE);
			boolean read = (usage & GpuBuffer.USAGE_MAP_READ) != 0, write = (usage & GpuBuffer.USAGE_MAP_WRITE) != 0;
			var allocation = VmaAllocationCreateInfo.calloc(stack).usage(VMA_MEMORY_USAGE_AUTO);
			if (read || write) {
				allocation.flags(VMA_ALLOCATION_CREATE_MAPPED_BIT
					| (read ? VMA_ALLOCATION_CREATE_HOST_ACCESS_RANDOM_BIT : VMA_ALLOCATION_CREATE_HOST_ACCESS_SEQUENTIAL_WRITE_BIT));
				if ((usage & GpuBuffer.USAGE_HINT_CLIENT_STORAGE) != 0) allocation.usage(VMA_MEMORY_USAGE_AUTO_PREFER_HOST);
			} else {
				allocation.usage(VMA_MEMORY_USAGE_AUTO_PREFER_DEVICE);
			}
			var buffer = stack.mallocLong(1);
			var pointer = stack.mallocPointer(1);
			var result = VmaAllocationInfo.calloc(stack);
			Vk.check(vmaCreateBuffer(allocator, info, allocation, buffer, pointer, result), "vmaCreateBuffer " + size);
			ByteBuffer mapped = read || write ? MemoryUtil.memByteBuffer(result.pMappedData(), Math.toIntExact(size)) : null;
			var created = new VulkanBuffer(this, usage, size, buffer.get(0), pointer.get(0), mapped);
			live.add(created);
			return created;
		}
	}

	@Override
	public GpuBuffer createBuffer(Supplier<String> label, int usage, ByteBuffer data) {
		var buffer = (VulkanBuffer) createBuffer(label, usage, data.remaining());
		// pode acontecer no meio de um passe (índices sequenciais): vai para o comando de preparo
		encoder.upload(MemoryUtil.memAddress(data), data.remaining(), buffer, 0, true);
		return buffer;
	}

	// ---- pipelines ----

	VulkanPipeline pipeline(RenderPipeline info) {
		return pipelines.computeIfAbsent(info, p -> compile(p, defaultShaderSource));
	}

	private VulkanPipeline compile(RenderPipeline info, ShaderSource source) {
		return new VulkanPipeline(this, info, source(source, info, ShaderType.VERTEX), source(source, info, ShaderType.FRAGMENT), compilers);
	}

	private record ShaderKey(Identifier id, ShaderType type, ShaderDefines defines) {}

	private String source(ShaderSource source, RenderPipeline info, ShaderType type) {
		Identifier id = type == ShaderType.VERTEX ? info.getVertexShader() : info.getFragmentShader();
		return sources.computeIfAbsent(new ShaderKey(id, type, info.getShaderDefines()), key -> {
			String text = source.get(id, type);
			return text == null ? null : GlslPreprocessor.injectDefines(text, key.defines);
		});
	}

	@Override
	public CompiledRenderPipeline precompilePipeline(RenderPipeline info, ShaderSource shaderSource) {
		ShaderSource source = shaderSource == null ? defaultShaderSource : shaderSource;
		// o jogo compila um por um na recarga: ao ver o primeiro, adianta os outros no pool.
		// Só depois de uma limpeza: a fonte usada antes disso, na abertura, não resolve moj_import.
		if (shaderSource != null && prewarm && RenderPipelines.getStaticPipelines().contains(info)) {
			prewarm = false;
			for (RenderPipeline other : RenderPipelines.getStaticPipelines()) {
				if (!pipelines.containsKey(other) && source(source, other, ShaderType.VERTEX) != null
						&& source(source, other, ShaderType.FRAGMENT) != null) {
					pipelines.put(other, compile(other, source));
				}
			}
		}
		return pipelines.computeIfAbsent(info, p -> compile(p, source));
	}

	@Override
	public void clearPipelineCache() {
		for (VulkanPipeline pipeline : pipelines.values()) encoder.defer(pipeline::destroy);
		pipelines.clear();
		sources.clear();
		prewarm = true;
	}

	// ---- informações ----

	@Override
	public String getImplementationInformation() {
		return renderer + " Vulkan " + version + ", " + vendor;
	}

	@Override
	public List<String> getLastDebugMessages() {
		return List.of();
	}

	@Override
	public boolean isDebuggingEnabled() {
		return false;
	}

	@Override
	public String getVendor() {
		return vendor;
	}

	@Override
	public String getBackendName() {
		return "Vulkan";
	}

	@Override
	public String getVersion() {
		return version;
	}

	@Override
	public String getRenderer() {
		return renderer;
	}

	@Override
	public int getMaxTextureSize() {
		return maxTextureSize;
	}

	@Override
	public int getUniformOffsetAlignment() {
		return uniformAlignment;
	}

	@Override
	public List<String> getEnabledExtensions() {
		return extensions;
	}

	@Override
	public int getMaxSupportedAnisotropy() {
		return maxAnisotropy;
	}

	@Override
	public void setVsync(boolean enabled) {
		vsync = enabled;
	}

	@Override
	public void presentFrame() {
		encoder.presentFrame(window);
	}

	@Override
	public boolean isZZeroToOne() {
		return false;
	}

	@Override
	public void close() {
		if (closed) return;
		try {
			encoder.flush(null);
		} catch (IllegalStateException e) {
			br.com.teamstardust.boost.StardustBoost.LOGGER.error("Falha no último envio", e);
		}
		presenter.close();
		closed = true;
		clearPipelineCache();
		compilers.shutdown();
		if (hills != null) hills.destroy();
		VulkanHills.attach(null);
		encoder.destroy();
		for (Object resource : live) {
			if (resource instanceof VulkanTextureView view) view.destroy();
		}
		for (Object resource : live) {
			switch (resource) {
				case VulkanBuffer buffer -> buffer.destroy();
				case VulkanTexture texture -> texture.destroy();
				case VulkanSampler sampler -> sampler.destroy();
				default -> {}
			}
		}
		live.clear();
		if (profiler != null) profiler.destroy();
		vkDestroyPipelineCache(handle, pipelineCache, null);
		vkDestroySemaphore(handle, timeline, null);
		vmaDestroyAllocator(allocator);
		vkDestroyDevice(handle, null);
		vkDestroySurfaceKHR(instance, surface, null);
		vkDestroyInstance(instance, null);
	}
}
