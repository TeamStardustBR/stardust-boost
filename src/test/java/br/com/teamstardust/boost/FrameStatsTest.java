package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class FrameStatsTest {
	@Test
	void separaMediaDoUmPorCentoMaisLento() {
		long[] frames = new long[200];
		Arrays.fill(frames, 1_000_000L);
		frames[3] = frames[150] = 10_000_000L;
		FrameStats s = FrameStats.of(frames);
		assertEquals(200, s.frames());
		assertEquals(1e9 * 200 / 218_000_000.0, s.avgFps(), 1e-6);
		assertEquals(100, s.low1Fps(), 1e-6);
		assertEquals(1.0, s.medianMs(), 1e-9);
	}

	@Test
	void amostraVaziaFalha() {
		assertThrows(IllegalArgumentException.class, () -> FrameStats.of(new long[0]));
	}
}
