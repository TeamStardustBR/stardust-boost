package br.com.teamstardust.boost;

/**
 * Liga o corte atrás dos morros só quando ele esconde bastante: o teste tem um custo quase fixo por quadro,
 * e o ganho é proporcional às faces que deixam de ser enviadas.
 */
final class HillsSwitch {
	/** Faces escondidas, na média, para ligar e para desligar. Numa GTX 1660 Super o teste se paga por volta de 70 mil. */
	static final int ON = 100_000, OFF = 70_000;
	private double average;
	private boolean on;

	boolean on() {
		return on;
	}

	void sample(long hiddenQuads) {
		average += (hiddenQuads - average) / 8;
		if (on ? average < OFF : average > ON) on = !on;
	}
}
