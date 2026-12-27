package dev.outercraft.test;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;

import org.lwjgl.opengl.GL33C;

/**
 * What the graphics card does in a frame, for how long and with how many corners, by the passes that the game and a shader pack draw in: it is asked
 * for the time where each begins, and all that it does from there to the next counts as that one's. Render thread only.
 */
public final class CardTimes {
	private static final int MOST = 1 << 16;
	/** What the card counts as handed over to be drawn (OpenGL's GL_VERTICES_SUBMITTED). */
	private static final int CORNERS = 0x82EE;
	private static final int[] STAMPS = new int[MOST], COUNTS = new int[MOST];
	private static final String[] LABELS = new String[MOST];
	private static final long[] CALLED = new long[MOST];
	private static int made, asked;
	private static boolean on;

	private CardTimes() {
	}

	/** Where something begins. */
	public static void mark(Supplier<String> label) {
		if (!on || asked == MOST) {
			return;
		}

		if (asked == made) {
			COUNTS[made] = GL33C.glGenQueries();
			STAMPS[made++] = GL33C.glGenQueries();
		}

		if (asked > 0) {
			GL33C.glEndQuery(CORNERS);
		}

		GL33C.glBeginQuery(CORNERS, COUNTS[asked]);

		GL33C.glQueryCounter(STAMPS[asked], GL33C.GL_TIMESTAMP);
		CALLED[asked] = System.nanoTime();
		LABELS[asked++] = label.get();
	}

	static void start() {
		asked = 0;
		on = true;
	}

	/** What took at least so many milliseconds of a frame, longest first: on the card, and in the render thread. Of those there are a few of in a frame, each by itself. */
	static String stop(double least) {
		on = false;

		if (asked > 0) {
			GL33C.glEndQuery(CORNERS);
		}

		Map<String, double[]> took = new HashMap<>();
		int frames = 0, first = -1, last = -1;

		Map<String, Integer> inThisOne = new HashMap<>();

		for (int i = 0; i < asked; i++) {
			if (LABELS[i].equals("frame")) {
				first = first < 0 ? i : first;
				last = i;
			}
		}

		for (int i = first; i < last; i++) {
			if (LABELS[i].equals("frame")) {
				frames++;
				inThisOne.clear();
			}

			int before = inThisOne.merge(LABELS[i], 1, Integer::sum);
			double[] sum = took.computeIfAbsent(LABELS[i] + (before <= 6 ? " " + before : " and more"), label -> new double[4]);
			sum[0] += (GL33C.glGetQueryObjecti64(STAMPS[i + 1], GL33C.GL_QUERY_RESULT) - GL33C.glGetQueryObjecti64(STAMPS[i], GL33C.GL_QUERY_RESULT)) / 1e6;
			sum[1] += (CALLED[i + 1] - CALLED[i]) / 1e6;
			sum[2]++;
			sum[3] += GL33C.glGetQueryObjecti64(COUNTS[i], GL33C.GL_QUERY_RESULT) / 1e3;
		}

		if (frames == 0) {
			return "no frames";
		}

		double n = frames, all = took.values().stream().mapToDouble(sum -> sum[0]).sum() / n;
		StringBuilder told = new StringBuilder(String.format(Locale.ROOT, "%d frames of %.2f ms", frames, all));
		took.entrySet().stream().filter(e -> Math.max(e.getValue()[0], e.getValue()[1]) / n >= least).sorted((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0]))
				.forEach(e -> told.append(String.format(Locale.ROOT, "%n   %.2f ms, %.2f of the thread's, %.0f thousand corners, %.1f times: %s", e.getValue()[0] / n, e.getValue()[1] / n, e.getValue()[3] / n,
						e.getValue()[2] / n, e.getKey())));
		return told.toString();
	}
}
