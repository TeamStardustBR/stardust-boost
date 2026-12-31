package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.EnumSet;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import net.minecraft.client.gui.font.TextRenderable;
import net.minecraft.client.gui.font.glyphs.BakedSheetGlyph;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Style;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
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

	/** A referência é o putBakedQuad default do jogo. */
	@Test
	void escreveOsMesmosBytesDoItem() {
		var material = new BakedQuad.MaterialInfo(null, null, null, -1, true, 7);
		var instance = new QuadInstance();
		for (int v = 0; v < 4; v++) {
			instance.setColor(v, 0x80FF4020 + v * 0x01030507);
			instance.setLightCoords(v, 0x00F000B0 - v * 0x00100010);
		}
		instance.setOverlayCoords(0x000A0003);
		float[][] scales = {{1, 1, 1}, {-1, -1, 1}, {0.7F, -1.9F, 3.1F}, {-2, -2, -2}};
		for (float[] scale : scales) {
			for (var direction : Direction.values()) {
				var quad = new BakedQuad(new Vector3f(0.1F, 0.2F, 0.3F), new Vector3f(1, 0.25F, -0.5F), new Vector3f(0.9F, 1.1F, 0), new Vector3f(-0.3F, 1, 0.5F),
					UVPair.pack(0.125F, 0.5F), UVPair.pack(0.25F, 0.5F), UVPair.pack(0.25F, 0.625F), UVPair.pack(0.125F, 0.625F), direction, material);
				var poses = new PoseStack();
				poses.translate(12.3F, -4.5F, 0.07F);
				poses.mulPose(new Quaternionf().rotationZYX(0.3F, 1.1F, -2.4F));
				poses.scale(scale[0], scale[1], scale[2]);
				compare(DefaultVertexFormat.ENTITY, 4, builder -> builder.putBakedQuad(poses.last(), quad, instance),
					own -> EntityVertices.write(own, quad, instance, poses.last()));
			}
		}
	}

	/** A referência é o renderRotatedQuad do jogo. */
	@Test
	void escreveOsMesmosBytesDaParticula() {
		class Game extends QuadParticleRenderState {
			void render(VertexConsumer builder, Quaternionf q, float scale) {
				renderRotatedQuad(builder, 12.3F, -4.5F, 0.07F, q.x, q.y, q.z, q.w, scale, 0.125F, 0.25F, 0.5F, 0.625F, 0x80FF4020, 0x00F000B0);
			}
		}
		var game = new Game();
		float[][] cases = {{0, 0, 0, 1}, {0.3F, 1.1F, -2.4F, 0.1F}, {-1.5F, 0.2F, 0.7F, 2.5F}, {3, -0.4F, 1, -0.3F}};
		for (float[] c : cases) {
			var rotation = new Quaternionf().rotationZYX(c[0], c[1], c[2]);
			compare(DefaultVertexFormat.PARTICLE, 4, builder -> game.render(builder, rotation, c[3]),
				own -> EntityVertices.writeParticle(own, 12.3F, -4.5F, 0.07F, rotation, c[3], 0.125F, 0.25F, 0.5F, 0.625F, 0x80FF4020, 0x00F000B0));
		}
	}

	/** A referência é o próprio glifo do jogo escrevendo com a pose; o nosso grava sem ela e a aplica depois. */
	@Test
	void escreveOsMesmosBytesDoTexto() {
		var sheet = new BakedSheetGlyph(() -> 6, null, null, 0.125F, 0.25F, 0.5F, 0.625F, 0.5F, 5.5F, 0.3F, 7.3F);
		var style = Style.EMPTY.withBold(true).withItalic(true);
		TextRenderable[] glyphs = {
			sheet.createGlyph(-17.5F, 10, 0x80FF4020, 0x803F1008, style, 1, 1),
			sheet.createGlyph(3, 0, -1, 0, Style.EMPTY, 0, 1),
			sheet.createEffect(-18.5F, 8, 20, 9, 0.01F, -1, 0xFF3F3F3F, 1),
			sheet.createEffect(-18.5F, -1, 20, 9, -0.01F, 0x40000000, 0, 0),
		};
		float[][] scales = {{1, 1, 1}, {-1, -1, 1}, {0.025F, -0.025F, 0.025F}, {0.7F, -1.9F, 3.1F}};
		for (float[] scale : scales) {
			var pose = new Matrix4f().translation(12.3F, -4.5F, 0.07F).rotateZYX(0.3F, 1.1F, -2.4F).scale(scale[0], scale[1], scale[2]);
			for (var glyph : glyphs) {
				var recorder = new FloatingTexts.Recorder();
				recorder.record(glyph);
				var run = recorder.take(null);
				assertFalse(recorder.unknown);
				compare(DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP, run.colors().length, builder -> glyph.render(pose, builder, 0x00F000B0, false),
					own -> EntityVertices.writeText(own, run.data(), run.colors(), pose, 0x00F000B0));
			}
		}
	}

	private static void compare(VertexFormat format, int vertices, Consumer<BufferBuilder> game, LongConsumer ours) {
		int stride = format.getVertexSize();
		int size = vertices * stride;
		long own = MemoryUtil.nmemCalloc(1, size);
		try (var memory = new ByteBufferBuilder(size)) {
			var builder = new BufferBuilder(memory, VertexFormat.Mode.QUADS, format);
			game.accept(builder);
			try (var mesh = builder.buildOrThrow()) {
				ours.accept(own);
				var expected = new byte[size];
				var actual = new byte[size];
				mesh.vertexBuffer().get(expected);
				MemoryUtil.memByteBuffer(own, size).get(actual);
				// o jogo não escreve o byte de enchimento do ENTITY
				if (format == DefaultVertexFormat.ENTITY) for (int i = 35; i < size; i += stride) expected[i] = 0;
				assertArrayEquals(expected, actual);
			}
		} finally {
			MemoryUtil.nmemFree(own);
		}
	}

	private static void compare(ModelPart.Cube cube, PoseStack.Pose pose, int color, int overlay, int light) {
		var geometry = EntityVertices.Geometry.of(cube.polygons);
		compare(DefaultVertexFormat.ENTITY, geometry.data().length / 5, builder -> cube.compile(pose, builder, light, overlay, color),
			own -> EntityVertices.write(own, geometry, pose, color, overlay, light));
	}
}
