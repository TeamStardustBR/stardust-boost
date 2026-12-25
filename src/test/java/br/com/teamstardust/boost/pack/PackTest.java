package br.com.teamstardust.boost.pack;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import br.com.teamstardust.boost.shaders.Expression;
import br.com.teamstardust.boost.shaders.ShaderTranslator.Field;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

class PackTest {
	private static float[] eval(String text, Map<String, float[]> variables) {
		return Expression.parse(text).eval(variables::get);
	}

	@Test
	void expressions() {
		var variables = Map.of("x", new float[] {18}, "v", new float[] {3, 4},
			"m", new float[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16}, "frameTime", new float[] {0});
		assertArrayEquals(new float[] {2}, eval("fmod(x, 16)", variables));
		assertArrayEquals(new float[] {6}, eval("m.1.1", variables));
		assertArrayEquals(new float[] {4}, eval("v.y", variables));
		assertArrayEquals(new float[] {3, -1}, eval("vec2(if(x > 1 && x < 20, 3, 4), if(x == 0 || !true, 1, -1))", variables));
		assertArrayEquals(new float[] {1}, eval("clamp(x, 0, 1)", variables));
		assertArrayEquals(new float[] {7}, eval("1 + 2 * 3", variables));
	}

	@Test
	void blockIds() {
		BlockIds ids = new BlockIds(Map.of("block.10", "water flowing_water", "block.11", "tall_grass:half=lower mod:plant",
			"block.12", "minecraft:tall_grass:half=upper"));
		assertEquals(10, ids.id("minecraft:water", Map.of("level", "3")));
		assertEquals(11, ids.id("minecraft:tall_grass", Map.of("half", "lower")));
		assertEquals(12, ids.id("minecraft:tall_grass", Map.of("half", "upper")));
		assertEquals(11, ids.id("mod:plant", Map.of()));
		assertEquals(-1, ids.id("minecraft:stone", Map.of()));
	}

	/** Um quadrado virado para cima, com u em +x e v em +z; o segundo quadrado é de outro bloco. */
	@Test
	void expandsTerrainVertices() {
		float[][] quad = {{0, 1, 0, 0, 0}, {0, 1, 1, 0, 1}, {1, 1, 1, 1, 1}, {1, 1, 0, 1, 0}};
		ByteBuffer from = MemoryUtil.memCalloc(8 * 28), to = MemoryUtil.memCalloc(8 * 52);
		for (int i = 0; i < 8; i++) {
			float[] v = quad[i % 4];
			for (int c = 0; c < 3; c++) from.putFloat(i * 28 + c * 4, v[c]);
			from.putFloat(i * 28 + 16, v[3]).putFloat(i * 28 + 20, v[4]);
		}
		TerrainFormat.expand(MemoryUtil.memAddress(from), MemoryUtil.memAddress(to), 8, new IntArrayList(new int[] {0, 7 << 1, 4, 9 << 1 | 1}));
		to.order(ByteOrder.nativeOrder());
		assertEquals(127, to.get(29)); // normal +y
		assertEquals(127, to.get(32)); // tangente +x
		assertEquals(-127, to.get(35)); // u × v aponta para baixo
		assertEquals(0.5f, to.getFloat(36));
		assertEquals(7, to.getFloat(44));
		assertEquals(0, to.getFloat(48));
		assertEquals(9, to.getFloat(4 * 52 + 44));
		assertEquals(1, to.getFloat(4 * 52 + 48));
		MemoryUtil.memFree(from);
		MemoryUtil.memFree(to);
	}

	@Test
	void writesStd140() {
		PackUniforms uniforms = new PackUniforms(Map.of("uniform.vec2.pair", "vec2(1.5, 2.5)", "variable.float.half", "0.5",
			"uniform.int.doubled", "half * 4"), 0, 160);
		ByteBuffer out = ByteBuffer.allocate(128).order(ByteOrder.nativeOrder());
		uniforms.write(out, List.of(new Field("int", "renderStage", 0, 0), new Field("mat3", "m", 0, 16), new Field("float", "d", 0, 64)),
			Map.of("m", "vec2(1, 1)", "d", "2.0 * 3.0"), 8);
		assertEquals(8, out.getInt(0));
		assertEquals(6, out.getFloat(64));
	}
}
