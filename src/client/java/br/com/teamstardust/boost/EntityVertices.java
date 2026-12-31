package br.com.teamstardust.boost;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** Escreve cubos de entidade, faces de item, partículas e texto direto na memória: a LWJGL recria um MemorySegment a cada memPut. */
public final class EntityVertices {
	public static final int STRIDE = 36;
	public static final int PARTICLE_STRIDE = 28;
	// static final: o JIT dobra o segmento e a escrita vira um mov
	private static final MemorySegment MEMORY = memory();

	private EntityVertices() {}

	/** Lado do BufferBuilder. */
	public interface Batch {
		/** @return endereço de {@code count} vértices do formato pedido, já contados, ou -1 se este buffer tem de seguir o jogo */
		long stardust$reserve(VertexFormat format, int count);
	}

	/** Vértices achatados (x, y, z em blocos, u, v); {@code data} é nulo se algum polígono não for quadrado. */
	public record Geometry(ModelPart.Polygon[] polygons, float @Nullable [] data) {
		public static Geometry of(ModelPart.Polygon[] polygons) {
			var snapshot = polygons.clone();
			var data = new float[snapshot.length * 20];
			int i = 0;
			for (var polygon : snapshot) {
				if (polygon.vertices().length != 4) return new Geometry(snapshot, null);
				for (var vertex : polygon.vertices()) {
					data[i++] = vertex.worldX();
					data[i++] = vertex.worldY();
					data[i++] = vertex.worldZ();
					data[i++] = vertex.u();
					data[i++] = vertex.v();
				}
			}
			return new Geometry(snapshot, data);
		}

		/** Outros mods podem trocar os polígonos de um cubo. */
		public boolean matches(ModelPart.Polygon[] current) {
			if (current.length != polygons.length) return false;
			for (int i = 0; i < current.length; i++) {
				if (current[i] != polygons[i]) return false;
			}
			return true;
		}
	}

	public static boolean supported() {
		return MEMORY != null;
	}

	private static MemorySegment memory() {
		if (ByteOrder.nativeOrder() != ByteOrder.LITTLE_ENDIAN) return null;
		try {
			return MemorySegment.NULL.reinterpret(Long.MAX_VALUE);
		} catch (RuntimeException e) {
			StardustBoost.LOGGER.warn("Sem acesso nativo: os vértices das entidades seguem o jogo", e);
			return null;
		}
	}

	/** Mesmos bytes de ModelPart.Cube.compile no formato ENTITY; o byte 35, que o jogo não escreve, fica 0. */
	public static void write(long address, Geometry geometry, PoseStack.Pose pose, int color, int overlay, int light) {
		float[] data = geometry.data;
		Matrix4f matrix = pose.pose();
		Vector3f scratch = new Vector3f();
		long abgr = (long) ARGB.toABGR(color) << 32;
		long packed = overlay & 0xFFFFFFFFL | (long) light << 32;
		int i = 0;
		for (var polygon : geometry.polygons) {
			pose.transformNormal(polygon.normal(), scratch);
			int normal = normal(scratch.x) | normal(scratch.y) << 8 | normal(scratch.z) << 16;
			for (int v = 0; v < 4; v++, i += 5, address += STRIDE) {
				matrix.transformPosition(data[i], data[i + 1], data[i + 2], scratch);
				MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address, pair(scratch.x, scratch.y));
				MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address + 8, Float.floatToRawIntBits(scratch.z) & 0xFFFFFFFFL | abgr);
				MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address + 16, pair(data[i + 3], data[i + 4]));
				MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address + 24, packed);
				MEMORY.set(ValueLayout.JAVA_INT_UNALIGNED, address + 32, normal);
			}
		}
	}

	/** Mesmos bytes de VertexConsumer.putBakedQuad num BufferBuilder ENTITY. */
	public static void write(long address, BakedQuad quad, QuadInstance instance, PoseStack.Pose pose) {
		Matrix4f matrix = pose.pose();
		Vector3f scratch = new Vector3f();
		pose.transformNormal(quad.direction().getUnitVec3f(), scratch);
		int normal = normal(scratch.x) | normal(scratch.y) << 8 | normal(scratch.z) << 16;
		int emission = quad.materialInfo().lightEmission();
		long overlay = instance.overlayCoords() & 0xFFFFFFFFL;
		for (int v = 0; v < 4; v++, address += STRIDE) {
			matrix.transformPosition(quad.position(v), scratch);
			long uv = quad.packedUV(v);
			MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address, pair(scratch.x, scratch.y));
			MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address + 8,
				Float.floatToRawIntBits(scratch.z) & 0xFFFFFFFFL | (long) ARGB.toABGR(instance.getColor(v)) << 32);
			MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address + 16, pair(UVPair.unpackU(uv), UVPair.unpackV(uv)));
			MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address + 24, overlay | (long) instance.getLightCoordsWithEmission(v, emission) << 32);
			MEMORY.set(ValueLayout.JAVA_INT_UNALIGNED, address + 32, normal);
		}
	}

	/** Mesmos bytes de QuadParticleRenderState.renderRotatedQuad num BufferBuilder PARTICLE. */
	public static void writeParticle(long address, float x, float y, float z, Quaternionf rotation, float scale,
			float u0, float u1, float v0, float v1, int color, int light) {
		Vector3f scratch = new Vector3f();
		int abgr = ARGB.toABGR(color);
		particleVertex(address, scratch.set(1.0F, -1.0F, 0.0F).rotate(rotation).mul(scale).add(x, y, z), u1, v1, abgr, light);
		particleVertex(address + PARTICLE_STRIDE, scratch.set(1.0F, 1.0F, 0.0F).rotate(rotation).mul(scale).add(x, y, z), u1, v0, abgr, light);
		particleVertex(address + 2 * PARTICLE_STRIDE, scratch.set(-1.0F, 1.0F, 0.0F).rotate(rotation).mul(scale).add(x, y, z), u0, v0, abgr, light);
		particleVertex(address + 3 * PARTICLE_STRIDE, scratch.set(-1.0F, -1.0F, 0.0F).rotate(rotation).mul(scale).add(x, y, z), u0, v1, abgr, light);
	}

	/** Mesmos bytes de BakedSheetGlyph num BufferBuilder POSITION_COLOR_TEX_LIGHTMAP; data tem x, y, z, u, v por vértice. */
	public static void writeText(long address, float[] data, int[] colors, Matrix4fc pose, int light) {
		Vector3f scratch = new Vector3f();
		for (int i = 0; i < colors.length; i++, address += PARTICLE_STRIDE) {
			pose.transformPosition(data[i * 5], data[i * 5 + 1], data[i * 5 + 2], scratch);
			MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address, pair(scratch.x, scratch.y));
			MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address + 8,
				Float.floatToRawIntBits(scratch.z) & 0xFFFFFFFFL | (long) ARGB.toABGR(colors[i]) << 32);
			MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address + 16, pair(data[i * 5 + 3], data[i * 5 + 4]));
			MEMORY.set(ValueLayout.JAVA_INT_UNALIGNED, address + 24, light);
		}
	}

	private static void particleVertex(long address, Vector3f position, float u, float v, int abgr, int light) {
		MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address, pair(position.x, position.y));
		MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address + 8, pair(position.z, u));
		MEMORY.set(ValueLayout.JAVA_LONG_UNALIGNED, address + 16, Float.floatToRawIntBits(v) & 0xFFFFFFFFL | (long) abgr << 32);
		MEMORY.set(ValueLayout.JAVA_INT_UNALIGNED, address + 24, light);
	}

	private static long pair(float low, float high) {
		return Float.floatToRawIntBits(low) & 0xFFFFFFFFL | (long) Float.floatToRawIntBits(high) << 32;
	}

	private static int normal(float c) {
		return (int) (Mth.clamp(c, -1.0F, 1.0F) * 127.0F) & 0xFF;
	}
}
