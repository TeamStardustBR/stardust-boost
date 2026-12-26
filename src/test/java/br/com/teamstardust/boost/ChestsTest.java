package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ChestsTest {
	/** Valores de light.glsl com as direções de Lighting.updateLevel. */
	@Test
	void sombreiaComoAsEntidadesDoJogo() {
		assertEquals(1, Chests.shade(0, 1, 0, false), 1e-3);
		assertEquals(0.4, Chests.shade(0, -1, 0, false), 1e-3);
		assertEquals(0.497, Chests.shade(1, 0, 0, false), 1e-3);
		assertEquals(0.740, Chests.shade(0, 0, -1, false), 1e-3);
		assertEquals(0.885, Chests.shade(0, 1, 0, true), 1e-3);
		assertEquals(0.885, Chests.shade(0, -1, 0, true), 1e-3);
	}
}
