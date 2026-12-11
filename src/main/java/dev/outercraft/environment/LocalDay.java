package dev.outercraft.environment;

import java.util.concurrent.atomic.AtomicReferenceArray;

import org.joml.Vector3d;

import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;

/**
 * The time of day at a place in the universe dimension, by its world (plot) coordinates.
 *
 * <p>Everywhere on or near the ground of one face has the same time (a face is flat, so the star is
 * equally high over all of it), so that answer is kept for the rest of the tick: the game asks for
 * many attributes, for every mob, every tick.
 */
public final class LocalDay {
	private record Entry(Universe universe, long time, double dayTicks) {
	}

	private static final int FRAMES_PER_BODY = Frame.SPACE_ID + 1;
	private static final int SLOTS = 64 * FRAMES_PER_BODY;
	private static final AtomicReferenceArray<Entry> CACHE = new AtomicReferenceArray<>(SLOTS);

	private LocalDay() {
	}

	/** Time of day (game day ticks, 0 to 24000) at a place at universe time {@code t}; noon in space and outside any body. */
	public static double at(double x, double y, double z, long t) {
		Universe universe = Universe.layout();
		Frame frame = universe.frameAt(x, y, z);

		if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
			return SolarTime.NOON;
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		return onFace(universe.own(frame.body()), frame.body(), frame.face(), p.x, p.y, p.z, t);
	}

	/** Time of day at {@code (bx, by, bz)} in a body's axes, by the up of {@code face}, at universe time {@code t}. */
	public static double onFace(Universe universe, BodySpec body, CubeFace face, double bx, double by, double bz, long t) {
		if (GravityField.blend(body, bx, by, bz) > 0) {
			// High above the ground the time also depends on height; rare enough not to keep.
			return SolarTime.dayTicks(universe, body, face, bx, by, bz, t);
		}

		int slot = body.index() * FRAMES_PER_BODY + face.ordinal();
		Entry kept = slot < SLOTS ? CACHE.get(slot) : null;

		if (kept != null && kept.universe() == universe && kept.time() == t) {
			return kept.dayTicks();
		}

		double ticks = SolarTime.dayTicks(universe, body, face, bx, by, bz, t);

		if (slot < SLOTS) {
			CACHE.set(slot, new Entry(universe, t, ticks));
		}

		return ticks;
	}
}
