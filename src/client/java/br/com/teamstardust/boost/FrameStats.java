package br.com.teamstardust.boost;

import java.util.Arrays;
import java.util.Locale;

/** Resumo de uma amostra de tempos de quadro. {@code low1Fps} é a média do 1% de quadros mais lentos. */
public record FrameStats(int frames, double avgFps, double low1Fps, double medianMs) {
	public static FrameStats of(long[] frameNanos) {
		if (frameNanos.length == 0) throw new IllegalArgumentException("nenhum quadro medido");
		long[] sorted = frameNanos.clone();
		Arrays.sort(sorted);
		int n = sorted.length;
		int worst = Math.max(1, n / 100);
		return new FrameStats(
			n,
			1e9 / Arrays.stream(sorted).average().orElseThrow(),
			1e9 / Arrays.stream(sorted, n - worst, n).average().orElseThrow(),
			sorted[n / 2] / 1e6
		);
	}

	@Override
	public String toString() {
		return String.format(Locale.ROOT, "%.0f FPS | 1%% low %.0f | mediana %.3f ms", avgFps, low1Fps, medianMs);
	}
}
