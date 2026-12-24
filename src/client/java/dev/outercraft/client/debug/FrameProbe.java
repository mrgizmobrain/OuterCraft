package dev.outercraft.client.debug;

import java.util.Arrays;
import java.util.Locale;

import org.jspecify.annotations.Nullable;

/**
 * Records how long each frame took, for measuring the mod's cost (used by the in-game test). Holds
 * the last few thousand frame times; recording is a single array write per frame. Each frame is marked
 * if the game ticked in it, so the frames with no tick tell what drawing alone takes. In the in-game tests a
 * tick also waits for the server's and for the test's own step (Fabric's client game tests run them in lockstep),
 * which no game does: the tests have that time left out ({@link #leaveOut}).
 */
public final class FrameProbe {
	private static final int CAPACITY = 65536;
	private static final long[] DURATIONS = new long[CAPACITY];
	private static final boolean[] TICKED = new boolean[CAPACITY];
	private static int count;
	private static volatile long last;
	private static boolean tickedSince;
	/** For tests: run once a frame, as the world is about to be drawn (null: nothing). */
	public static volatile @Nullable Runnable onFrame;

	private FrameProbe() {
	}

	/** Called once per frame, from the render thread. */
	public static void frame(long nanos) {
		if (last != 0 && count < CAPACITY) {
			TICKED[count] = tickedSince;
			DURATIONS[count++] = nanos - last;
		}

		last = nanos;
		tickedSince = false;
		Runnable also = onFrame;

		if (also != null) {
			also.run();
		}
	}

	/** When the last frame was, for a watcher on another thread (see the tests' LookChecks). */
	public static long lastFrame() {
		return last;
	}

	/** For the in-game tests, from the render thread: time spent waiting for the test, not to be counted in the frame it is in. */
	public static void leaveOut(long nanos) {
		if (last != 0) {
			last += nanos;
		}
	}

	/** Called as the game ticks, from the render thread. */
	public static void ticked() {
		tickedSince = true;
	}

	/** Forgets everything recorded so far. */
	public static void reset() {
		count = 0;
		last = 0;
	}

	/** Frame-time figures for everything since the last {@link #reset}. */
	public record Stats(int frames, double averageMillis, double p95Millis, double worstMillis, int over50Millis, int untickedFrames, double untickedAverageMillis) {
		public double fps() {
			return averageMillis > 0 ? 1000 / averageMillis : 0;
		}

		/** What the frames would come to by drawing alone: from the frames with no tick in them. */
		public double drawingFps() {
			return untickedAverageMillis > 0 ? 1000 / untickedAverageMillis : 0;
		}

		@Override
		public String toString() {
			return String.format(Locale.ROOT, "%d frames, %.0f fps on average, frame time %.1f ms average / %.1f ms 95th percentile / %.1f ms worst, %d frames over 50 ms; "
					+ "%d frames with no tick in them, %.2f ms on average (%.0f fps by drawing alone)",
					frames, fps(), averageMillis, p95Millis, worstMillis, over50Millis, untickedFrames, untickedAverageMillis, drawingFps());
		}
	}

	/** The slowest frames since the last reset, in milliseconds, each with its position (frame number). */
	public static String worst(int n) {
		Integer[] order = new Integer[count];

		for (int i = 0; i < count; i++) {
			order[i] = i;
		}

		Arrays.sort(order, (a, b) -> Long.compare(DURATIONS[b], DURATIONS[a]));
		StringBuilder sb = new StringBuilder();

		for (int i = 0; i < Math.min(n, order.length); i++) {
			sb.append(String.format(Locale.ROOT, "%s#%d %.1f ms", i == 0 ? "" : ", ", order[i], DURATIONS[order[i]] / 1e6));
		}

		return sb.toString();
	}

	public static Stats stats() {
		long[] sorted = Arrays.copyOf(DURATIONS, count);

		if (sorted.length == 0) {
			return new Stats(0, 0, 0, 0, 0, 0, 0);
		}

		int unticked = 0;
		long untickedTotal = 0;

		for (int i = 0; i < count; i++) {
			if (!TICKED[i]) {
				unticked++;
				untickedTotal += DURATIONS[i];
			}
		}

		Arrays.sort(sorted);
		long total = 0;
		int slow = 0;

		for (long d : sorted) {
			total += d;

			if (d > 50_000_000L) {
				slow++;
			}
		}

		return new Stats(sorted.length, total / 1e6 / sorted.length, sorted[(int) Math.min(sorted.length - 1, Math.floor(sorted.length * 0.95))] / 1e6,
				sorted[sorted.length - 1] / 1e6, slow, unticked, unticked == 0 ? 0 : untickedTotal / 1e6 / unticked);
	}
}
