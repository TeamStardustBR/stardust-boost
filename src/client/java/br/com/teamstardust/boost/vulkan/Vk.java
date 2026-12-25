package br.com.teamstardust.boost.vulkan;

import static org.lwjgl.vulkan.VK13.*;

import com.mojang.blaze3d.platform.CompareOp;
import com.mojang.blaze3d.platform.DestFactor;
import com.mojang.blaze3d.platform.SourceFactor;
import com.mojang.blaze3d.textures.TextureFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkMemoryBarrier2;

/** Checagem de erro e conversões de enums. */
final class Vk {
	private Vk() {}

	static void check(int result, String what) {
		if (result < 0) throw new IllegalStateException(what + ": VkResult " + result);
	}

	/**
	 * Barreira global: as imagens ficam sempre em GENERAL, então não há transição por recurso.
	 * shortcut: barreira larga entre passes; refinar por recurso se o perfil de GPU mostrar espera aqui.
	 */
	static void barrier(VkCommandBuffer cmd, long dstStage, long dstAccess) {
		try (MemoryStack stack = MemoryStack.stackPush()) {
			var memory = VkMemoryBarrier2.calloc(1, stack).sType$Default()
				.srcStageMask(VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT).srcAccessMask(VK_ACCESS_2_MEMORY_WRITE_BIT)
				.dstStageMask(dstStage).dstAccessMask(dstAccess);
			vkCmdPipelineBarrier2(cmd, VkDependencyInfo.calloc(stack).sType$Default().pMemoryBarriers(memory));
		}
	}

	static void barrier(VkCommandBuffer cmd) {
		barrier(cmd, VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK_ACCESS_2_MEMORY_READ_BIT | VK_ACCESS_2_MEMORY_WRITE_BIT);
	}

	static int format(TextureFormat format) {
		return switch (format) {
			case RGBA8 -> VK_FORMAT_R8G8B8A8_UNORM;
			case RED8 -> VK_FORMAT_R8_UNORM;
			case RED8I -> VK_FORMAT_R8_SINT;
			case DEPTH32 -> VK_FORMAT_D32_SFLOAT;
		};
	}

	/** Atributos de 3 bytes são lidos como 4 (o formato do jogo sempre tem o byte de preenchimento). */
	static int format(VertexFormatElement element) {
		int count = element.count();
		boolean normalized = element.normalized();
		return switch (element.type()) {
			case FLOAT -> new int[]{VK_FORMAT_R32_SFLOAT, VK_FORMAT_R32G32_SFLOAT, VK_FORMAT_R32G32B32_SFLOAT, VK_FORMAT_R32G32B32A32_SFLOAT}[count - 1];
			case UBYTE -> count > 2 ? (normalized ? VK_FORMAT_R8G8B8A8_UNORM : VK_FORMAT_R8G8B8A8_UINT)
				: count == 2 ? (normalized ? VK_FORMAT_R8G8_UNORM : VK_FORMAT_R8G8_UINT) : (normalized ? VK_FORMAT_R8_UNORM : VK_FORMAT_R8_UINT);
			case BYTE -> count > 2 ? (normalized ? VK_FORMAT_R8G8B8A8_SNORM : VK_FORMAT_R8G8B8A8_SINT)
				: count == 2 ? (normalized ? VK_FORMAT_R8G8_SNORM : VK_FORMAT_R8G8_SINT) : (normalized ? VK_FORMAT_R8_SNORM : VK_FORMAT_R8_SINT);
			case USHORT -> count > 2 ? (normalized ? VK_FORMAT_R16G16B16A16_UNORM : VK_FORMAT_R16G16B16A16_UINT)
				: count == 2 ? (normalized ? VK_FORMAT_R16G16_UNORM : VK_FORMAT_R16G16_UINT) : (normalized ? VK_FORMAT_R16_UNORM : VK_FORMAT_R16_UINT);
			case SHORT -> count > 2 ? (normalized ? VK_FORMAT_R16G16B16A16_SNORM : VK_FORMAT_R16G16B16A16_SINT)
				: count == 2 ? (normalized ? VK_FORMAT_R16G16_SNORM : VK_FORMAT_R16G16_SINT) : (normalized ? VK_FORMAT_R16_SNORM : VK_FORMAT_R16_SINT);
			case UINT -> new int[]{VK_FORMAT_R32_UINT, VK_FORMAT_R32G32_UINT, VK_FORMAT_R32G32B32_UINT, VK_FORMAT_R32G32B32A32_UINT}[count - 1];
			case INT -> new int[]{VK_FORMAT_R32_SINT, VK_FORMAT_R32G32_SINT, VK_FORMAT_R32G32B32_SINT, VK_FORMAT_R32G32B32A32_SINT}[count - 1];
		};
	}

	static int indexType(VertexFormat.IndexType type) {
		return type == VertexFormat.IndexType.SHORT ? VK_INDEX_TYPE_UINT16 : VK_INDEX_TYPE_UINT32;
	}

	static int topology(VertexFormat.Mode mode) {
		return switch (mode) {
			// LINES do jogo são quadriláteros expandidos no shader
			case LINES, TRIANGLES, QUADS -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
			case DEBUG_LINES -> VK_PRIMITIVE_TOPOLOGY_LINE_LIST;
			case DEBUG_LINE_STRIP -> VK_PRIMITIVE_TOPOLOGY_LINE_STRIP;
			case POINTS -> VK_PRIMITIVE_TOPOLOGY_POINT_LIST;
			case TRIANGLE_STRIP -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
			case TRIANGLE_FAN -> VK_PRIMITIVE_TOPOLOGY_TRIANGLE_FAN; // shortcut: MoltenVK não tem leque; converter se o macOS for testado
		};
	}

	static int compare(CompareOp op) {
		return switch (op) {
			case ALWAYS_PASS -> VK_COMPARE_OP_ALWAYS;
			case LESS_THAN -> VK_COMPARE_OP_LESS;
			case LESS_THAN_OR_EQUAL -> VK_COMPARE_OP_LESS_OR_EQUAL;
			case EQUAL -> VK_COMPARE_OP_EQUAL;
			case NOT_EQUAL -> VK_COMPARE_OP_NOT_EQUAL;
			case GREATER_THAN_OR_EQUAL -> VK_COMPARE_OP_GREATER_OR_EQUAL;
			case GREATER_THAN -> VK_COMPARE_OP_GREATER;
			case NEVER_PASS -> VK_COMPARE_OP_NEVER;
		};
	}

	static int factor(SourceFactor factor) {
		return factor(factor.name());
	}

	static int factor(DestFactor factor) {
		return factor(factor.name());
	}

	private static int factor(String name) {
		return switch (name) {
			case "ZERO" -> VK_BLEND_FACTOR_ZERO;
			case "ONE" -> VK_BLEND_FACTOR_ONE;
			case "SRC_COLOR" -> VK_BLEND_FACTOR_SRC_COLOR;
			case "ONE_MINUS_SRC_COLOR" -> VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR;
			case "SRC_ALPHA" -> VK_BLEND_FACTOR_SRC_ALPHA;
			case "ONE_MINUS_SRC_ALPHA" -> VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
			case "DST_COLOR" -> VK_BLEND_FACTOR_DST_COLOR;
			case "ONE_MINUS_DST_COLOR" -> VK_BLEND_FACTOR_ONE_MINUS_DST_COLOR;
			case "DST_ALPHA" -> VK_BLEND_FACTOR_DST_ALPHA;
			case "ONE_MINUS_DST_ALPHA" -> VK_BLEND_FACTOR_ONE_MINUS_DST_ALPHA;
			case "CONSTANT_COLOR" -> VK_BLEND_FACTOR_CONSTANT_COLOR;
			case "ONE_MINUS_CONSTANT_COLOR" -> VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_COLOR;
			case "CONSTANT_ALPHA" -> VK_BLEND_FACTOR_CONSTANT_ALPHA;
			case "ONE_MINUS_CONSTANT_ALPHA" -> VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_ALPHA;
			case "SRC_ALPHA_SATURATE" -> VK_BLEND_FACTOR_SRC_ALPHA_SATURATE;
			default -> throw new IllegalArgumentException(name);
		};
	}
}
