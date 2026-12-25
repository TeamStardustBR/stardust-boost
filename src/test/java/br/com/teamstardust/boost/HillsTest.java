package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

class HillsTest {
	@Test
	void caixaContemVerticesForaDaSecaoEAcumulaCamadas() {
		ByteBuffer b = ByteBuffer.allocateDirect(16 * 2).order(ByteOrder.nativeOrder());
		b.putFloat(-0.5f).putFloat(3).putFloat(2).putInt(0).putFloat(4).putFloat(17.5f).putFloat(1).putInt(0).flip();
		float[] box = FaceGroups.bounds(null, b, 16, 2);
		assertArrayEquals(new float[] {-0.5f, 3, 1, 4, 17.5f, 2}, box);
		b.putFloat(0, 9);
		assertArrayEquals(new float[] {-0.5f, 3, 1, 9, 17.5f, 2}, FaceGroups.bounds(box, b, 16, 2));
	}

	@Test
	void cameraPertoDaCaixaContaComoDentro() {
		float[] box = {0, 0, 0, 16, 16, 16};
		assertTrue(Hills.near(box, 8, 8, 8));
		assertTrue(Hills.near(box, -1.9, 8, 17.9));
		assertFalse(Hills.near(box, -2.1, 8, 8));
		assertFalse(Hills.near(box, 8, 18.1, 8));
	}

	@Test
	void ligaEDesligaComHisterese() {
		HillsSwitch s = new HillsSwitch();
		for (int i = 0; i < 100; i++) s.sample((HillsSwitch.ON + HillsSwitch.OFF) / 2);
		assertFalse(s.on());
		for (int i = 0; i < 100; i++) s.sample(HillsSwitch.ON * 2);
		assertTrue(s.on());
		for (int i = 0; i < 100; i++) s.sample((HillsSwitch.ON + HillsSwitch.OFF) / 2);
		assertTrue(s.on());
		for (int i = 0; i < 100; i++) s.sample(0);
		assertFalse(s.on());
	}
}
