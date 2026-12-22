package dev.outercraft.client.debug;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import net.minecraft.util.Util;
import net.minecraft.util.profiling.ActiveProfiler;
import net.minecraft.util.profiling.ProfileResults;
import net.minecraft.util.profiling.ResultField;

/**
 * For finding where slow frames go (used by the in-game test): while armed, every frame is profiled with
 * the game's own profiler (its push and pop zones, wall-clock time, waits included), and the full
 * breakdown of any frame slower than {@link #thresholdNanos} is written to {@code debug/} in the run folder.
 */
public final class SlowFrames {
	/** How slow a frame is written out (nanoseconds; tests may lower it). */
	public static volatile long thresholdNanos = 40_000_000L;
	private static volatile boolean armed;
	/** How many slow frames have been written since arming. */
	public static final AtomicInteger saved = new AtomicInteger();
	/**
	 * The most time a frame took since arming, leaving out running the queued tasks, which in the in-game tests
	 * is mostly the client waiting for the server's tick (the test framework keeps them in step), in nanoseconds.
	 */
	public static final AtomicLong slowestOwn = new AtomicLong();

	private SlowFrames() {
	}

	public static void arm(boolean on) {
		if (on) {
			saved.set(0);
			slowestOwn.set(0);
		}

		armed = on;
	}

	public static boolean armed() {
		return armed;
	}

	/** A profiler for one frame, which writes itself out at its end if the frame was slow. */
	public static ActiveProfiler frame() {
		// (Its "ticks" go from 0 to 1 over the frame: the game divides by them writing it out.)
		int[] ticks = {0};
		return new ActiveProfiler(Util.timeSource(), () -> ticks[0], () -> true) {
			@Override
			public void endTick() {
				super.endTick();
				ticks[0] = 1;
				ProfileResults results = getResults();
				double queued = 0;

				for (ResultField field : results.getTimes("root")) {
					if (field.name.equals("scheduledExecutables")) {
						queued = field.globalPercentage / 100;
					}
				}

				slowestOwn.accumulateAndGet((long) (results.getNanoDuration() * (1 - queued)), Math::max);

				if (results.getNanoDuration() >= thresholdNanos) {
					int n = saved.incrementAndGet();
					results.saveResults(Path.of("debug", "outercraft-slow-frame-" + n + "-" + results.getNanoDuration() / 1_000_000 + "ms.txt"));
				}
			}
		};
	}
}
