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

	private final long segmentNanos;
	private final Consumer<Result> onDone;
	private final LongArrayList off = new LongArrayList(), on = new LongArrayList();
	private final float startYaw;
	private int segment;
	private long segmentStart, lastFrame;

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
		StardustBoost.measure(isOn(0));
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
			StardustBoost.measure(isOn(segment));
		}
		float yaw = startYaw + 360f * (now - segmentStart) / segmentNanos;
		mc.player.setYRot(yaw);
		mc.player.yRotO = yaw;
	}

	private static void finish() {
		active = null;
		StardustBoost.measure(true);
	}
}
