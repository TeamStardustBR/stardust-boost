package br.com.teamstardust.boost.pack;

import br.com.teamstardust.boost.mixin.MeshDataAccessor;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.EnumMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import org.lwjgl.system.MemoryUtil;

/** O vértice de terreno com o que os pacotes pedem a mais: normal, tangente, centro da textura e id do bloco. */
public final class TerrainFormat {
	private static final VertexFormatElement TANGENT = VertexFormatElement.register(7, 0, VertexFormatElement.Type.BYTE, true, 4);
	private static final VertexFormatElement MID_TEX = VertexFormatElement.register(8, 0, VertexFormatElement.Type.FLOAT, false, 2);
	private static final VertexFormatElement ENTITY = VertexFormatElement.register(9, 0, VertexFormatElement.Type.FLOAT, false, 2);
	public static final VertexFormat FORMAT = VertexFormat.builder()
		.add("Position", VertexFormatElement.POSITION)
		.add("Color", VertexFormatElement.COLOR)
		.add("UV0", VertexFormatElement.UV0)
		.add("UV2", VertexFormatElement.UV2)
		.add("Normal", VertexFormatElement.NORMAL)
		.padding(1)
		.add("at_tangent", TANGENT)
		.add("mc_midTexCoord", MID_TEX)
		.add("mc_Entity", ENTITY)
		.build();
	/** Divisível pelos dois tamanhos de vértice: os buffers do jogo servem às malhas antigas e às novas. */
	public static final int ALIGNMENT = 28 * 13;
	private static final int SOURCE = 28, SIZE = 52;

	/** Uma por compilação de seção: em que vértice de cada camada começa cada bloco. */
	private static final class Compile {
		BlockState state;
		final EnumMap<ChunkSectionLayer, IntArrayList> ranges = new EnumMap<>(ChunkSectionLayer.class);
	}

	private static final ThreadLocal<Compile> COMPILING = new ThreadLocal<>();
	private static final ConcurrentHashMap<BlockState, Integer> CACHE = new ConcurrentHashMap<>();
	private static volatile BlockIds ids = new BlockIds(java.util.Map.of());

	private TerrainFormat() {}

	static void ids(BlockIds current) {
		ids = current;
		CACHE.clear();
	}

	public static void begin() {
		if (Shaders.active()) COMPILING.set(new Compile());
		else COMPILING.remove();
	}

	public static void block(BlockState state) {
		Compile compile = COMPILING.get();
		if (compile != null) compile.state = state;
	}

	/** Chamado antes de cada face: anota quando o bloco da camada muda. */
	public static void quad(ChunkSectionLayer layer, int vertex) {
		Compile compile = COMPILING.get();
		if (compile == null) return;
		IntArrayList ranges = compile.ranges.computeIfAbsent(layer, k -> new IntArrayList());
		int entity = entity(compile.state);
		if (ranges.isEmpty() || ranges.getInt(ranges.size() - 1) != entity) {
			ranges.add(vertex);
			ranges.add(entity);
		}
	}

	/** id &lt;&lt; 1 | fluido */
	private static int entity(BlockState state) {
		int id = CACHE.computeIfAbsent(state, s -> ids.id(BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString(),
			s.getValues().collect(Collectors.toMap(v -> v.property().getName(), v -> v.valueName()))));
		return id << 1 | (state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock ? 1 : 0);
	}

	/** Na thread de compilação, antes da ordenação por face: a malha pronta ganha os atributos. */
	public static void finish(SectionCompiler.Results results, SectionBufferBuilderPack buffers) {
		Compile compile = COMPILING.get();
		if (compile == null) return;
		COMPILING.remove();
		results.renderedLayers.forEach((layer, mesh) -> expand(mesh, buffers.buffer(layer), compile.ranges.get(layer)));
	}

	private static void expand(MeshData mesh, ByteBufferBuilder builder, IntArrayList ranges) {
		MeshData.DrawState state = mesh.drawState();
		int count = state.vertexCount();
		long to = builder.reserve(count * SIZE);
		MeshDataAccessor access = (MeshDataAccessor) mesh;
		ByteBufferBuilder.Result old = access.stardust$vertexResult();
		// depois do reserve, que pode mudar o bloco de lugar
		ByteBuffer from = old.byteBuffer();
		expand(MemoryUtil.memAddress(from), to, count, ranges);
		access.stardust$vertexResult(builder.build());
		access.stardust$drawState(new MeshData.DrawState(FORMAT, count, state.indexCount(), state.mode(), state.indexType()));
		old.close();
	}

	/** {@code ranges}: pares (primeiro vértice, id &lt;&lt; 1 | fluido) em ordem. */
	static void expand(long from, long to, int vertices, IntArrayList ranges) {
		int range = 0;
		float[] p = new float[12], uv = new float[8];
		for (int quad = 0; quad * 4 < vertices; quad++) {
			long source = from + (long) quad * 4 * SOURCE, target = to + (long) quad * 4 * SIZE;
			for (int v = 0; v < 4; v++) {
				for (int c = 0; c < 3; c++) p[v * 3 + c] = MemoryUtil.memGetFloat(source + v * SOURCE + c * 4);
				for (int c = 0; c < 2; c++) uv[v * 2 + c] = MemoryUtil.memGetFloat(source + v * SOURCE + 16 + c * 4);
			}
			// normal pelas diagonais
			float ax = p[6] - p[0], ay = p[7] - p[1], az = p[8] - p[2];
			float bx = p[9] - p[3], by = p[10] - p[4], bz = p[11] - p[5];
			float nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
			float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
			if (length > 0) {
				nx /= length;
				ny /= length;
				nz /= length;
			}
			// tangente: a direção em que u cresce
			float ex = p[3] - p[0], ey = p[4] - p[1], ez = p[5] - p[2], fx = p[6] - p[0], fy = p[7] - p[1], fz = p[8] - p[2];
			float du1 = uv[2] - uv[0], dv1 = uv[3] - uv[1], du2 = uv[4] - uv[0], dv2 = uv[5] - uv[1];
			float det = du1 * dv2 - du2 * dv1;
			float sign = det < 0 ? -1 : 1;
			float tx = (ex * dv2 - fx * dv1) * sign, ty = (ey * dv2 - fy * dv1) * sign, tz = (ez * dv2 - fz * dv1) * sign;
			float vx = (fx * du1 - ex * du2) * sign, vy = (fy * du1 - ey * du2) * sign, vz = (fz * du1 - ez * du2) * sign;
			float t = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
			if (t > 0) {
				tx /= t;
				ty /= t;
				tz /= t;
			}
			float w = (ny * tz - nz * ty) * vx + (nz * tx - nx * tz) * vy + (nx * ty - ny * tx) * vz < 0 ? -1 : 1;
			float midU = (uv[0] + uv[2] + uv[4] + uv[6]) / 4, midV = (uv[1] + uv[3] + uv[5] + uv[7]) / 4;
			while (ranges != null && range + 2 < ranges.size() && ranges.getInt(range + 2) <= quad * 4) range += 2;
			int entity = ranges == null || ranges.isEmpty() ? -2 : ranges.getInt(range + 1);
			for (int v = 0; v < 4; v++) {
				long o = target + (long) v * SIZE;
				MemoryUtil.memCopy(source + (long) v * SOURCE, o, SOURCE);
				bytes(o + 28, nx, ny, nz, 0);
				bytes(o + 32, tx, ty, tz, w);
				MemoryUtil.memPutFloat(o + 36, midU);
				MemoryUtil.memPutFloat(o + 40, midV);
				MemoryUtil.memPutFloat(o + 44, entity >> 1);
				MemoryUtil.memPutFloat(o + 48, entity & 1);
			}
		}
	}

	private static void bytes(long at, float x, float y, float z, float w) {
		MemoryUtil.memPutByte(at, (byte) Math.round(x * 127));
		MemoryUtil.memPutByte(at + 1, (byte) Math.round(y * 127));
		MemoryUtil.memPutByte(at + 2, (byte) Math.round(z * 127));
		MemoryUtil.memPutByte(at + 3, (byte) Math.round(w * 127));
	}
}
