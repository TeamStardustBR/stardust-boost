package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.util.shaderc.Shaderc.*;
import static org.lwjgl.vulkan.KHRPushDescriptor.VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR;
import static org.lwjgl.vulkan.KHRPushDescriptor.vkCmdPushDescriptorSetKHR;
import static org.lwjgl.vulkan.VK13.*;

import br.com.teamstardust.boost.Hills;
import br.com.teamstardust.boost.TerrainRenderer;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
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
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;

/** Compute e desenho das caixas do corte atrás dos morros, com layout próprio. */
public final class VulkanHills implements Hills.Backend {
	/** Bindings 0..3 são SSBOs; 4..6, os uniforms do jogo. */
	private static final int STORAGE = 4, BINDINGS = 7;
	private static final int STAGES = VK_SHADER_STAGE_COMPUTE_BIT | VK_SHADER_STAGE_VERTEX_BIT | VK_SHADER_STAGE_FRAGMENT_BIT;
	private static VulkanDevice device;

	private final long setLayout, layout, compute, vertex, fragment;
	private long boxes;
	private int boxesFormat;

	private VulkanHills() {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var bindings = VkDescriptorSetLayoutBinding.calloc(BINDINGS, stack);
			for (int i = 0; i < BINDINGS; i++) bindings.get(i).binding(i).descriptorType(type(i)).descriptorCount(1).stageFlags(STAGES);
			var out = stack.mallocLong(1);
			var setInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack).sType$Default()
				.flags(VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR).pBindings(bindings);
			Vk.check(vkCreateDescriptorSetLayout(device.handle, setInfo, null, out), "vkCreateDescriptorSetLayout");
			setLayout = out.get(0);
			var push = VkPushConstantRange.calloc(1, stack).stageFlags(STAGES).size(16);
			var layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack).sType$Default().setLayoutCount(1).pSetLayouts(stack.longs(setLayout))
				.pPushConstantRanges(push);
			Vk.check(vkCreatePipelineLayout(device.handle, layoutInfo, null, out), "vkCreatePipelineLayout");
			layout = out.get(0);
			vertex = module("box.vsh", shaderc_vertex_shader);
			fragment = module("box.fsh", shaderc_fragment_shader);
			long shader = module("cull.comp", shaderc_compute_shader);
			var info = VkComputePipelineCreateInfo.calloc(1, stack).sType$Default().layout(layout);
			info.stage().sType$Default().stage(VK_SHADER_STAGE_COMPUTE_BIT).module(shader).pName(stack.UTF8("main"));
			Vk.check(vkCreateComputePipelines(device.handle, device.pipelineCache, info, null, out), "vkCreateComputePipelines");
			compute = out.get(0);
			vkDestroyShaderModule(device.handle, shader, null);
		}
	}

	static void attach(VulkanDevice current) {
		device = current;
	}

	/** @return null sem escrita em buffer no fragment shader, ou se não compilar */
	public static VulkanHills current() {
		if (device == null || !device.fragmentStores) return null;
		if (device.hills == null) device.hills = new VulkanHills();
		return device.hills;
	}

	private static int type(int binding) {
		return binding < STORAGE ? VK_DESCRIPTOR_TYPE_STORAGE_BUFFER : VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER;
	}

	private static long module(String name, int kind) {
		ByteBuffer code = null;
		try (MemoryStack stack = MemoryStack.stackPush()) {
			code = ShaderCompiler.spirv(name, Hills.source(name), kind);
			var out = stack.mallocLong(1);
			Vk.check(vkCreateShaderModule(device.handle, VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(code), null, out), "vkCreateShaderModule");
			return out.get(0);
		} catch (ShaderCompiler.Failure e) {
			throw new IllegalStateException(name + ": " + e.getMessage(), e);
		} finally {
			MemoryUtil.memFree(code);
		}
	}

	@Override
	public void cull(int phase) {
		VkCommandBuffer cmd = device.encoder.commands();
		Vk.barrier(cmd);
		vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, compute);
		bind(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, phase, Hills.boxes(), Hills.visible(), TerrainRenderer.commandBuffer(), Hills.stats());
		vkCmdDispatch(cmd, (Hills.commands() + 63) / 64, 1, 1);
		Vk.barrier(cmd);
	}

	/** Dentro do passe do terreno, para testar contra a profundidade que ele acabou de escrever. */
	void boxes(VkCommandBuffer cmd, int colorFormat) {
		if (boxes == 0 || boxesFormat != colorFormat) {
			if (boxes != 0) {
				long old = boxes;
				device.encoder.defer(() -> vkDestroyPipeline(device.handle, old, null));
			}
			boxes = graphics(colorFormat);
			boxesFormat = colorFormat;
		}
		vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, boxes);
		bind(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, 0, Hills.boxes(), Hills.visible(), TerrainRenderer.commandBuffer(), Hills.stats());
		vkCmdDraw(cmd, 36, Hills.sections(), 0, 0);
	}

	private void bind(VkCommandBuffer cmd, int point, int phase, GpuBuffer... storage) {
		GpuBufferSlice[] slices = new GpuBufferSlice[BINDINGS];
		for (int i = 0; i < STORAGE; i++) slices[i] = storage[i].slice();
		slices[4] = RenderSystem.getProjectionMatrixBuffer();
		slices[5] = RenderSystem.getGlobalSettingsUniform().slice();
		slices[6] = Hills.sectionUniform();
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var writes = VkWriteDescriptorSet.calloc(BINDINGS, stack);
			for (int i = 0; i < BINDINGS; i++) {
				writes.get(i).sType$Default().dstBinding(i).descriptorCount(1).descriptorType(type(i)).pBufferInfo(VkDescriptorBufferInfo.calloc(1, stack)
					.buffer(((VulkanBuffer) slices[i].buffer()).handle).offset(slices[i].offset()).range(slices[i].length()));
			}
			vkCmdPushDescriptorSetKHR(cmd, point, layout, 0, writes);
			vkCmdPushConstants(cmd, layout, STAGES, 0, stack.ints(Hills.frame(), Hills.opaqueCommands(), Hills.commands(), phase));
		}
	}

	/** Só teste de profundidade: não escreve cor nem profundidade. */
	private long graphics(int colorFormat) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var stages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
			stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT).module(vertex).pName(stack.UTF8("main"));
			stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT).module(fragment).pName(stack.UTF8("main"));
			var vertexInput = VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default();
			var assembly = VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default().topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST);
			var viewport = VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default().viewportCount(1).scissorCount(1);
			var raster = VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default()
				.polygonMode(VK_POLYGON_MODE_FILL).cullMode(VK_CULL_MODE_NONE).lineWidth(1);
			var multisample = VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default().rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);
			var depth = VkPipelineDepthStencilStateCreateInfo.calloc(stack).sType$Default().depthTestEnable(true)
				.depthCompareOp(VK_COMPARE_OP_LESS_OR_EQUAL);
			var blend = VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default()
				.pAttachments(VkPipelineColorBlendAttachmentState.calloc(1, stack));
			var dynamic = VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default()
				.pDynamicStates(stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));
			var rendering = VkPipelineRenderingCreateInfo.calloc(stack).sType$Default()
				.colorAttachmentCount(1).pColorAttachmentFormats(stack.ints(colorFormat)).depthAttachmentFormat(VK_FORMAT_D32_SFLOAT);
			var create = VkGraphicsPipelineCreateInfo.calloc(1, stack).sType$Default().pNext(rendering)
				.pStages(stages).pVertexInputState(vertexInput).pInputAssemblyState(assembly).pViewportState(viewport)
				.pRasterizationState(raster).pMultisampleState(multisample).pDepthStencilState(depth)
				.pColorBlendState(blend).pDynamicState(dynamic).layout(layout);
			var out = stack.mallocLong(1);
			Vk.check(vkCreateGraphicsPipelines(device.handle, device.pipelineCache, create, null, out), "vkCreateGraphicsPipelines");
			return out.get(0);
		}
	}

	/** Com a GPU já ociosa. */
	void destroy() {
		if (boxes != 0) vkDestroyPipeline(device.handle, boxes, null);
		vkDestroyPipeline(device.handle, compute, null);
		vkDestroyPipelineLayout(device.handle, layout, null);
		vkDestroyDescriptorSetLayout(device.handle, setLayout, null);
		vkDestroyShaderModule(device.handle, vertex, null);
		vkDestroyShaderModule(device.handle, fragment, null);
	}
}
