package dev.outercraft.client.handoff;

import java.util.Deque;

/**
 * The client's queue of light updates (the light that comes with each chunk the server sends), worked through a
 * few milliseconds a frame. The game works through a tenth of it a frame, but all of it at once once a thousand or
 * more are waiting; crossing an edge brings the new face's chunks in a rush past that, and the whole of it in one
 * frame held the picture still for some 40 ms (found on 2026-12-20, "walking over an edge it still drops quite a
 * few frames": the slowest frame of a crossing was 83% working out light). Worked through within a budget instead,
 * the rush is gone in a few frames, and no frame waits on it.
 */
public final class LightCatchUp {
	private LightCatchUp() {
	}

	/** How long a frame spends on light updates past the first (nanoseconds). */
	static final long BUDGET_NANOS = 2_000_000L;
	/**
	 * Updates done a frame whatever the time. One: a new chunk's light can take a millisecond (all its sections' light
	 * taken in and marked to be built again), so ten, as the game does at the least, took 9 ms in a frame.
	 */
	static final int LEAST = 1;

	/** For tests: the most updates found waiting at the start of a frame, and the longest a frame spent on them (nanoseconds). */
	public static volatile int mostWaiting;
	public static volatile long longestNanos;

	/** A frame's share of the queue: as the game takes it while fewer than a thousand wait, but never past the budget once the first is done. */
	public static void poll(Deque<Runnable> queue) {
		int size = queue.size();

		if (size == 0) {
			return;
		}

		mostWaiting = Math.max(mostWaiting, size);
		// (Not those that come in meanwhile: what follows on a chunk's light waits until that is taken in, as the frame's light work ends.)
		int share = size < 1000 ? Math.min(size, Math.max(10, size / 10)) : size;
		long start = System.nanoTime(), until = start + BUDGET_NANOS;

		for (int i = 0; i < share; i++) {
			if (i >= LEAST && System.nanoTime() > until) {
				break;
			}

			Runnable update = queue.poll();

			if (update == null) {
				break;
			}

			update.run();
		}

		longestNanos = Math.max(longestNanos, System.nanoTime() - start);
	}

	/** For tests: forgets what was measured. */
	public static void reset() {
		mostWaiting = 0;
		longestNanos = 0;
	}
}
