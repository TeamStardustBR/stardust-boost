package br.com.teamstardust.boost;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AnimationsTest {
	@Test
	void drawsInUseSkipsOutOfUseAndRedrawsOnReturn() {
		var usage = new Animations.Usage();
		int late = Animations.KEEP * 10;
		// o primeiro desenho sai mesmo sem uso
		assertFalse(usage.plan(late, true, false));
		assertFalse(usage.skip());

		usage.touch(late);
		usage.plan(late + Animations.KEEP, true, false);
		assertFalse(usage.skip(), "em uso há pouco");

		usage.plan(late + Animations.KEEP + 1, true, false);
		assertTrue(usage.skip(), "fora de uso");
		usage.resume();
		usage.plan(late + Animations.KEEP + 2, false, false);

		usage.touch(late + 100);
		usage.resume();
		assertTrue(usage.plan(late + 100, false, false), "o que mudou fora de uso é redesenhado");
		assertFalse(usage.plan(late + 100, false, false), "uma vez só");
	}

	@Test
	void redrawsWhenTurnedOffAndKeepsWhatNeverChanged() {
		var usage = new Animations.Usage();
		int late = Animations.KEEP * 10;
		usage.plan(late, true, false);
		usage.plan(late, false, false);
		assertTrue(usage.skip());
		usage.resume();
		assertFalse(usage.plan(late, false, true), "nada mudou");
		assertFalse(usage.skip());
		usage.plan(late, true, false);
		usage.resume();
		assertTrue(usage.plan(late, false, true), "desligado, o atrasado volta");
	}
}
