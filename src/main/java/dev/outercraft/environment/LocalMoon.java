package dev.outercraft.environment;

import java.util.concurrent.atomic.AtomicReferenceArray;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.MoonPhases;
import dev.outercraft.universe.Universe;

/**
 * The moon phase at a place in the universe dimension: that of the body the place belongs to (see
 * {@link MoonPhases}). Kept for the rest of the tick, since the game asks often (slime spawning).
 */
public final class LocalMoon {
	private record Entry(Universe universe, long time, int phase) {
	}

	private static final int SLOTS = 64;
	private static final AtomicReferenceArray<Entry> CACHE = new AtomicReferenceArray<>(SLOTS);

	private LocalMoon() {
	}

	/** The game's phase number over the body at this place at universe time {@code t}, or -1 where there is none. */
	public static int phaseAt(double x, double z, long t) {
		Universe universe = Universe.layout();
		Frame frame = universe.groundFrameAt(x, z);

		if (frame == null) {
			return -1;
		}

		BodySpec body = frame.body();
		universe = universe.own(body);
		int slot = body.index();
		Entry kept = slot < SLOTS ? CACHE.get(slot) : null;

		if (kept != null && kept.universe() == universe && kept.time() == t) {
			return kept.phase();
		}

		int phase = MoonPhases.phase(universe, body, t);

		if (slot < SLOTS) {
			CACHE.set(slot, new Entry(universe, t, phase));
		}

		return phase;
	}
}
