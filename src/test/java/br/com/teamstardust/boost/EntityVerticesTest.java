package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.EnumSet;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.core.Direction;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

class EntityVerticesTest {
	/** A referência é o próprio ModelPart.Cube.compile do jogo (sem mixins no teste). */
	@Test
	void escreveOsMesmosBytesQueOJogo() {
		float[][] scales = {{1, 1, 1}, {-1, -1, 1}, {0.7F, -1.9F, 3.1F}, {-2, -2, -2}};
		for (float[] scale : scales) {
			for (boolean mirror : new boolean[] {false, true}) {
				var cube = new ModelPart.Cube(3, 5, -4, -6, -2, 8, 12, 4, 0.25F, 0.5F, 0, mirror, 64, 32, EnumSet.allOf(Direction.class));
				var poses = new PoseStack();
				poses.translate(12.3F, -4.5F, 0.07F);
				poses.mulPose(new Quaternionf().rotationZYX(0.3F, 1.1F, -2.4F));
				poses.scale(scale[0], scale[1], scale[2]);
				compare(cube, poses.last(), 0x80FF4020, 0x000A0003, 0x00F000B0);
			}
		}
	}

	private static void compare(ModelPart.Cube cube, PoseStack.Pose pose, int color, int overlay, int light) {
		var geometry = EntityVertices.Geometry.of(cube.polygons);
		int size = geometry.data().length / 5 * EntityVertices.STRIDE;
		long own = MemoryUtil.nmemCalloc(1, size);
		try (var memory = new ByteBufferBuilder(size)) {
			var builder = new BufferBuilder(memory, VertexFormat.Mode.QUADS, DefaultVertexFormat.ENTITY);
			cube.compile(pose, builder, light, overlay, color);
			try (var mesh = builder.buildOrThrow()) {
				EntityVertices.write(own, geometry, pose, color, overlay, light);
				var expected = new byte[size];
				var actual = new byte[size];
				mesh.vertexBuffer().get(expected);
				MemoryUtil.memByteBuffer(own, size).get(actual);
				for (int i = 35; i < size; i += EntityVertices.STRIDE) expected[i] = 0; // o jogo não escreve esse byte
				assertArrayEquals(expected, actual);
			}
		} finally {
			MemoryUtil.nmemFree(own);
		}
	}
}
