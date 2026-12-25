package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.vulkan.KHRPushDescriptor.VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR;
import static org.lwjgl.vulkan.VK13.*;

import br.com.teamstardust.boost.StardustBoost;
import com.mojang.blaze3d.pipeline.CompiledRenderPipeline;
import com.mojang.blaze3d.pipeline.DepthStencilState;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.PolygonMode;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkGraphicsPipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineColorBlendAttachmentState;
import org.lwjgl.vulkan.VkPipelineColorBlendStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDepthStencilStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDynamicStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineInputAssemblyStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPipelineMultisampleStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineRasterizationStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineRenderingCreateInfo;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkPipelineVertexInputStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineViewportStateCreateInfo;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;
import org.lwjgl.vulkan.VkVertexInputAttributeDescription;
import org.lwjgl.vulkan.VkVertexInputBindingDescription;

/** Compilado no pool; os formatos dos alvos definem as variantes. */
final class VulkanPipeline implements CompiledRenderPipeline {
	private record Compiled(long vertex, long fragment, long setLayout, long layout, ShaderRewriter.Program program) {}

	private final VulkanDevice device;
	final RenderPipeline info;
	private final CompletableFuture<Compiled> compiled;
	private final Int2LongOpenHashMap variants = new Int2LongOpenHashMap();

	/** As fontes já têm os defines; nulas se o jogo não as encontrou. */
	VulkanPipeline(VulkanDevice device, RenderPipeline info, String vertexSource, String fragmentSource, Executor executor) {
		this.device = device;
		this.info = info;
		this.compiled = CompletableFuture.supplyAsync(() -> compile(vertexSource, fragmentSource), executor);
	}

	private Compiled compile(String vertexSource, String fragmentSource) {
		if (vertexSource == null || fragmentSource == null) {
			StardustBoost.LOGGER.error("Couldn't find shader source for pipeline {}", info.getLocation());
			return null;
		}
		try (var spirv = ShaderCompiler.compile(info.getLocation().toString().replace(':', '/'), vertexSource, fragmentSource,
				info.getVertexFormat().getElementAttributeNames()); MemoryStack stack = MemoryStack.stackPush()) {
			var out = stack.mallocLong(1);
			var module = VkShaderModuleCreateInfo.calloc(stack).sType$Default();
			Vk.check(vkCreateShaderModule(device.handle, module.pCode(spirv.vertex()), null, out), "vkCreateShaderModule");
			long vertex = out.get(0);
			Vk.check(vkCreateShaderModule(device.handle, module.pCode(spirv.fragment()), null, out), "vkCreateShaderModule");
			long fragment = out.get(0);

			var bindings = spirv.program().bindings();
			var layoutBindings = VkDescriptorSetLayoutBinding.calloc(bindings.size(), stack);
			for (int i = 0; i < bindings.size(); i++) {
				layoutBindings.get(i).binding(i).descriptorType(descriptorType(bindings.get(i).kind())).descriptorCount(1)
					.stageFlags(VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT);
			}
			var setInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default().flags(VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR)
				.pBindings(bindings.isEmpty() ? null : layoutBindings);
			Vk.check(vkCreateDescriptorSetLayout(device.handle, setInfo, null, out), "vkCreateDescriptorSetLayout");
			long setLayout = out.get(0);
			var layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack).sType$Default().setLayoutCount(1).pSetLayouts(stack.longs(setLayout));
			Vk.check(vkCreatePipelineLayout(device.handle, layoutInfo, null, out), "vkCreatePipelineLayout");

			var result = new Compiled(vertex, fragment, setLayout, out.get(0), spirv.program());
			// a variante mais comum já sai pronta do pool
			boolean depth = info.wantsDepthTexture();
			// os de shader pack só rodam nos alvos do pacote, cujos formatos só o passe sabe
			if (!info.getLocation().getPath().startsWith("pack/")) {
				int[] formats = {VK_FORMAT_R8G8B8A8_UNORM};
				synchronized (variants) {
					variants.put(key(VK_FORMAT_R8G8B8A8_UNORM, 1, depth), create(result, formats, 1, depth));
				}
			}
			return result;
		} catch (Exception e) {
			StardustBoost.LOGGER.error("Couldn't compile pipeline {}: {}", info.getLocation(), e.getMessage());
			return null;
		}
	}

	static int descriptorType(ShaderRewriter.Kind kind) {
		return switch (kind) {
			case UNIFORM_BUFFER -> VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
			case SAMPLER -> VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
			case TEXEL_BUFFER -> VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER;
			case STORAGE_IMAGE -> VK_DESCRIPTOR_TYPE_STORAGE_IMAGE;
			case STORAGE_BUFFER -> VK_DESCRIPTOR_TYPE_STORAGE_BUFFER;
		};
	}

	@Override
	public boolean isValid() {
		return compiled.join() != null;
	}

	List<ShaderRewriter.Binding> bindings() {
		return compiled.join().program.bindings();
	}

	long layout() {
		return compiled.join().layout;
	}

	int binding(String name) {
		List<ShaderRewriter.Binding> bindings = bindings();
		for (int i = 0; i < bindings.size(); i++) if (bindings.get(i).name().equals(name)) return i;
		return -1;
	}

	int texelFormat(String name) {
		for (var uniform : info.getUniforms()) {
			if (uniform.name().equals(name) && uniform.textureFormat() != null) return Vk.format(uniform.textureFormat());
		}
		return Vk.format(TextureFormat.RED8I);
	}

	boolean hasVertices() {
		return info.getVertexFormat().getVertexSize() > 0;
	}

	/** @param formats identifica o conjunto de anexos: o formato, se há um só */
	private static int key(int formats, int writes, boolean depth) {
		return formats << 9 | writes << 1 | (depth ? 1 : 0);
	}

	/** @param writes um bit por anexo que o programa escreve */
	long variant(int id, int[] formats, int writes, boolean depth) {
		Compiled c = compiled.join();
		synchronized (variants) {
			return variants.computeIfAbsent(key(id, writes, depth), k -> create(c, formats, writes, depth));
		}
	}

	private long create(Compiled c, int[] formats, int writes, boolean depth) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var stages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
			stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT).module(c.vertex).pName(stack.UTF8("main"));
			stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT).module(c.fragment).pName(stack.UTF8("main"));

			VertexFormat format = info.getVertexFormat();
			var elements = format.getElements();
			boolean section = c.program.sectionAttribute();
			int bindingCount = (hasVertices() ? 1 : 0) + (section ? 1 : 0);
			var bindings = VkVertexInputBindingDescription.calloc(bindingCount, stack);
			var attributes = VkVertexInputAttributeDescription.calloc((hasVertices() ? elements.size() : 0) + (section ? 1 : 0), stack);
			int a = 0;
			if (hasVertices()) {
				bindings.get(0).binding(0).stride(format.getVertexSize()).inputRate(VK_VERTEX_INPUT_RATE_VERTEX);
				for (int i = 0; i < elements.size(); i++) {
					attributes.get(a++).location(i).binding(0).format(Vk.format(elements.get(i))).offset(format.getOffset(elements.get(i)));
				}
			}
			if (section) {
				bindings.get(bindingCount - 1).binding(1).stride(16).inputRate(VK_VERTEX_INPUT_RATE_INSTANCE);
				attributes.get(a).location(ShaderRewriter.SECTION_LOCATION).binding(1).format(VK_FORMAT_R32G32B32A32_SINT);
			}
			var vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default()
				.pVertexBindingDescriptions(bindingCount == 0 ? null : bindings)
				.pVertexAttributeDescriptions(attributes.capacity() == 0 ? null : attributes);

			var assembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default().topology(Vk.topology(info.getVertexFormatMode()));
			var viewport = VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default().viewportCount(1).scissorCount(1);
			DepthStencilState state = info.getDepthStencilState();
			var raster = VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default()
				.polygonMode(info.getPolygonMode() == PolygonMode.WIREFRAME && device.wireframe ? VK_POLYGON_MODE_LINE : VK_POLYGON_MODE_FILL)
				.cullMode(info.isCull() ? VK_CULL_MODE_BACK_BIT : VK_CULL_MODE_NONE)
				.frontFace(VK_FRONT_FACE_CLOCKWISE) // o viewport não é invertido: o y cresce para "cima" da imagem do OpenGL
				.lineWidth(1);
			if (state != null && (state.depthBiasConstant() != 0 || state.depthBiasScaleFactor() != 0)) {
				raster.depthBiasEnable(true).depthBiasConstantFactor(state.depthBiasConstant()).depthBiasSlopeFactor(state.depthBiasScaleFactor());
			}
			var multisample = VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default().rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);
			var depthStencil = VkPipelineDepthStencilStateCreateInfo.calloc(stack).sType$Default();
			if (state != null && depth) {
				depthStencil.depthTestEnable(true).depthWriteEnable(state.writeDepth()).depthCompareOp(Vk.compare(state.depthTest()));
			}
			var color = info.getColorTargetState();
			var attachment = VkPipelineColorBlendAttachmentState.calloc(formats.length, stack);
			for (int i = 0; i < formats.length; i++) {
				var state_i = attachment.get(i);
				state_i.colorWriteMask((writes >> i & 1) != 0 ? color.writeMask() : 0);
				color.blendFunction().ifPresent(blend -> state_i.blendEnable(true)
					.srcColorBlendFactor(Vk.factor(blend.sourceColor())).dstColorBlendFactor(Vk.factor(blend.destColor()))
					.srcAlphaBlendFactor(Vk.factor(blend.sourceAlpha())).dstAlphaBlendFactor(Vk.factor(blend.destAlpha()))
					.colorBlendOp(VK_BLEND_OP_ADD).alphaBlendOp(VK_BLEND_OP_ADD));
			}
			var blend = VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default().pAttachments(attachment);
			var dynamic = VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default()
				.pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));
			var rendering = VkPipelineRenderingCreateInfo.calloc(stack).sType$Default()
				.colorAttachmentCount(formats.length).pColorAttachmentFormats(stack.ints(formats))
				.depthAttachmentFormat(depth ? VK_FORMAT_D32_SFLOAT : VK_FORMAT_UNDEFINED);

			var create = VkGraphicsPipelineCreateInfo.calloc(1, stack).sType$Default().pNext(rendering)
				.pStages(stages).pVertexInputState(vertexInput).pInputAssemblyState(assembly).pViewportState(viewport)
				.pRasterizationState(raster).pMultisampleState(multisample).pDepthStencilState(depthStencil)
				.pColorBlendState(blend).pDynamicState(dynamic).layout(c.layout);
			var out = stack.mallocLong(1);
			Vk.check(vkCreateGraphicsPipelines(device.handle, device.pipelineCache, create, null, out), "vkCreateGraphicsPipelines");
			return out.get(0);
		}
	}

	/** Espera a compilação e libera; chamado só quando a GPU já não usa o pipeline. */
	void destroy() {
		Compiled c = compiled.join();
		if (c == null) return;
		for (long pipeline : variants.values()) vkDestroyPipeline(device.handle, pipeline, null);
		vkDestroyPipelineLayout(device.handle, c.layout, null);
		vkDestroyDescriptorSetLayout(device.handle, c.setLayout, null);
		vkDestroyShaderModule(device.handle, c.vertex, null);
		vkDestroyShaderModule(device.handle, c.fragment, null);
	}
}
