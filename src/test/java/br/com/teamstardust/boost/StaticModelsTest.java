package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class StaticModelsTest {
	/** Valores de light.glsl com as direções de Lighting.updateLevel. */
	@Test
	void sombreiaComoAsEntidadesDoJogo() {
		assertEquals(1, StaticModels.shade(0, 1, 0, false), 1e-3);
		assertEquals(0.4, StaticModels.shade(0, -1, 0, false), 1e-3);
		assertEquals(0.497, StaticModels.shade(1, 0, 0, false), 1e-3);
		assertEquals(0.740, StaticModels.shade(0, 0, -1, false), 1e-3);
		assertEquals(0.885, StaticModels.shade(0, 1, 0, true), 1e-3);
		assertEquals(0.885, StaticModels.shade(0, -1, 0, true), 1e-3);
	}

	@Test
	void inverteOSentidoMantendoADiagonal() {
		float[] face = new float[20];
		for (int i = 0; i < 20; i++) face[i] = i / 5;
		float[] back = StaticModels.reversed(face);
		assertArrayEquals(new float[] {0, 3, 2, 1}, new float[] {back[0], back[5], back[10], back[15]});
		assertArrayEquals(face, StaticModels.reversed(back));
	}
}
