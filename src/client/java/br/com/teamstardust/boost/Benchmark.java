package br.com.teamstardust.boost;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;

/**
 * Compara o jogo com e sem as otimizações na mesma sessão. A ordem sem/com/com/sem,
 * repetida, cancela aquecimento da JIT e carga externa; cada trecho dá a mesma volta de câmera.
 */
public final class Benchmark {
	public record Result(FrameStats off, FrameStats on) {
		public double gainPercent() {
			return (on.avgFps() / off.avgFps() - 1) * 100;
		}
	}

	public static final int SEGMENTS = 12;
	private static Benchmark active;
	/** Uma volta de câmera sem medir: o jogo só remonta as seções que aparecem na tela. */
	private static final long SETTLE_NANOS = 2_000_000_000L;

	private final long segmentNanos;
	private final Consumer<Result> onDone;
	private final LongArrayList off = new LongArrayList(), on = new LongArrayList();
	private final float startYaw;
	private int segment;
	private long segmentStart, lastFrame, settleStart;

	private Benchmark(int seconds, float startYaw, Consumer<Result> onDone) {
		this.segmentNanos = seconds * 1_000_000_000L;
		this.startYaw = startYaw;
		this.onDone = onDone;
	}

	private static boolean isOn(int segment) {
		return segment % 4 == 1 || segment % 4 == 2;
	}

	/** @return false se já houver um benchmark em andamento */
	public static boolean start(Minecraft mc, int secondsPerSegment, Consumer<Result> onDone) {
		if (active != null) return false;
		active = new Benchmark(secondsPerSegment, mc.player.getYRot(), onDone);
		if (StardustBoost.measure(isOn(0))) active.settleStart = System.nanoTime();
		return true;
	}

	public static void onFrame(Minecraft mc) {
		AutoBench.onFrame(mc);
		if (active != null) active.frame(mc);
	}

	private void frame(Minecraft mc) {
		if (mc.player == null) { // saiu do mundo no meio
			finish();
			return;
		}
		long now = System.nanoTime();
		if (settleStart != 0) {
			// em servidor movimentado a fila pode nunca esvaziar
			if (now - settleStart < SETTLE_NANOS || now - settleStart < 5 * SETTLE_NANOS && !mc.levelRenderer.hasRenderedAllSections()) {
				turn(mc, (now - settleStart) / (float) SETTLE_NANOS);
				return;
			}
			settleStart = 0;
			lastFrame = 0;
		}
		if (lastFrame == 0) {
			segmentStart = now;
		} else {
			(isOn(segment) ? on : off).add(now - lastFrame);
		}
		lastFrame = now;
		if (now - segmentStart >= segmentNanos) {
			if (++segment == SEGMENTS) {
				mc.player.setYRot(startYaw);
				finish();
				onDone.accept(new Result(FrameStats.of(off.toLongArray()), FrameStats.of(on.toLongArray())));
				return;
			}
			segmentStart = now;
			if (StardustBoost.measure(isOn(segment))) settleStart = now;
		}
		turn(mc, (now - segmentStart) / (float) segmentNanos);
	}

	private void turn(Minecraft mc, float part) {
		float yaw = startYaw + 360 * part;
		mc.player.setYRot(yaw);
		mc.player.yRotO = yaw;
	}

	private static void finish() {
		active = null;
		StardustBoost.measure(true);
	}
}
