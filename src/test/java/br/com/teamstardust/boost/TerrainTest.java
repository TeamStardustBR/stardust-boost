package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.buffers.GpuBuffer;
import java.nio.ByteBuffer;
import org.junit.jupiter.api.Test;

class TerrainTest {
	private static final String SOURCE = """
		#version 330
		layout(std140) uniform ChunkSection {
		    mat4 ModelViewMat;
		    float ChunkVisibility;
		    ivec2 TextureSize;
		    ivec3 ChunkPosition;
		};
		void main() {
		    vec3 pos = vec3(ChunkPosition) * ChunkVisibility;
		}
		""";

	@Test
	void derivaVerticeEFragmento() {
		String vertex = TerrainShader.derive(SOURCE, true);
		assertTrue(vertex.contains("float stardust_unusedVisibility;\n    ivec2 TextureSize;\n    ivec3 stardust_unusedPosition;"));
		assertTrue(vertex.indexOf("layout(location = 10) in ivec4") > vertex.indexOf("};"));
		assertTrue(vertex.contains("void main() {\n\tstardust_visibility = intBitsToFloat(stardust_Section.w);"));
		String fragment = TerrainShader.derive(SOURCE, false);
		assertTrue(fragment.contains("flat in float stardust_visibility;\n#define ChunkVisibility stardust_visibility"));
		assertTrue(!fragment.contains("stardust_Section"));
	}

	@Test
	void fonteInesperadoVoltaAoJogo() {
		assertNull(TerrainShader.derive("void main() {}", true));
		assertNull(TerrainShader.derive(SOURCE.replace("void main()", "void other()"), true));
		assertNull(TerrainShader.derive(SOURCE.replace("float ChunkVisibility;", ""), false));
	}

	@Test
	void codificaComandosDeTrasParaFrenteSemReordenar() {
		GpuBuffer a = buffer(), b = buffer();
		var batch = new TerrainBatch(true);
		batch.add(a, null, null, 6, 0, 100, 0);
		batch.add(b, null, null, 12, 1, 200, 1);
		batch.add(a, null, null, 18, 2, 300, 2);
		batch.add(a, null, null, 24, 3, 400, 3);
		assertEquals(3, batch.runCount());
		assertArrayEquals(new int[] {
			24, 1, 3, 400, 3,
			18, 1, 2, 300, 2,
			12, 1, 1, 200, 1,
			6, 1, 0, 100, 0,
		}, write(batch));
		assertEquals(40, batch.run(1).offset);
	}

	@Test
	void opacoAgrupaPorBuffer() {
		GpuBuffer a = buffer(), b = buffer();
		var batch = new TerrainBatch(false);
		batch.add(a, null, null, 6, 0, 0, 0);
		batch.add(b, null, null, 12, 0, 0, 1);
		batch.add(a, null, null, 18, 0, 0, 2);
		assertEquals(2, batch.runCount());
		assertArrayEquals(new int[] {6, 1, 0, 0, 0, 18, 1, 0, 0, 2, 12, 1, 0, 0, 1}, write(batch));
		batch.reset();
		assertEquals(0, batch.commandCount());
	}

	private static int[] write(TerrainBatch batch) {
		ByteBuffer out = ByteBuffer.allocate(batch.commandCount() * TerrainBatch.COMMAND_BYTES);
		batch.write(out);
		int[] ints = new int[out.capacity() / 4];
		out.flip().asIntBuffer().get(ints);
		return ints;
	}

	private static GpuBuffer buffer() {
		return new GpuBuffer(32, 16) {
			@Override
			public boolean isClosed() {
				return false;
			}

			@Override
			public void close() {}
		};
	}
}
