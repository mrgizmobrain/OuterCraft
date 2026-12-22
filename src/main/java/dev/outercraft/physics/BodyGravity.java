package dev.outercraft.physics;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.world.level.Level;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * How hard each body pulls at its surface, compared with the game's normal gravity: in proportion to
 * its size, so the home planet is normal, small moons let you leap and drift down, and the biggest
 * planets make you heavy. Falls hurt in proportion too: falling a block on a moon at a third of
 * normal gravity lands like falling a third of a block at home.
 *
 * <p>Applies on a body's faces (and the air above them); in space, orbital gravity takes over.
 */
public final class BodyGravity {
	private static final double MIN = 0.35, MAX = 1.5;

	private BodyGravity() {
	}

	/** Surface gravity of a body as a multiple of the game's own. */
	public static double factor(BodySpec body) {
		return Math.clamp(body.halfWidth() / (128.0 * body.scale()), MIN, MAX);
	}

	/** Planets up to this heavy leave a normal jump able to clear a block (it peaks at about 1.06 blocks here). */
	public static final double JUMPS_A_BLOCK_UP_TO = 1.25;

	/**
	 * How much stronger than normal a jump is on a body of this gravity: not at all up to
	 * {@link #JUMPS_A_BLOCK_UP_TO}, and above it just enough to clear a block, the same height as
	 * there, so heavy planets have no one-block ruts that players and mobs cannot get out of. Gravity
	 * still feels heavy: the jump is quicker and falls hurt more.
	 */
	public static double jumpBoost(double factor) {
		return factor > JUMPS_A_BLOCK_UP_TO ? Math.sqrt(factor / JUMPS_A_BLOCK_UP_TO) : 1;
	}

	/**
	 * How much of a body's pull is left this far from its center ({@link #coreDistance}, straight out from its middle
	 * since the core is a ball): all of it down to twice the hollow core's radius, then less and less, and none at all
	 * in the core itself, where all six faces' pulls meet and cancel.
	 */
	public static double coreFade(BodySpec body, double height) {
		int core = body.coreHalfWidth();
		return Math.clamp((height - core) / core, 0, 1);
	}

	/**
	 * The multiple at a place, with its height: as {@link #factorAt(Level, double, double)}, less deep
	 * inside a body toward its hollow core ({@link #coreFade}).
	 */
	public static double factorAt(Level level, double x, double y, double z) {
		double factor = factorAt(level, x, z);

		if (factor == 0 || !UniverseDimension.is(level)) {
			return factor;
		}

		Frame frame = Universe.layout().frameAt(x, y, z);
		return frame != null && frame.isFace() && frame.body().hasSurface() ? factor * coreFade(frame.body(), coreDistance(frame, x, y, z)) : factor;
	}

	/**
	 * How far a point of a face's map is from its body's middle, as the core's pull and weightlessness go by: the straight
	 * distance, as the core is a ball (since 2026-12-21), so the weightless space round it is a ball too.
	 */
	public static double coreDistance(Frame frame, double x, double y, double z) {
		return frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d()).length();
	}

	/**
	 * Round the hollow core, out to where this share of the pull is back ({@link #coreFade}), there is
	 * too little to stand or fall by: things there are weightless, and get about as in the core (see
	 * {@link Weightless}), so that no one hangs just outside it with almost nothing pulling and nothing
	 * to push on.
	 */
	public static final double WEIGHTLESS_FADE = 0.25;

	/** How far from a body's center (along a face's axis) it is weightless: its hollow core and a little round it ({@link #WEIGHTLESS_FADE}). */
	public static double weightlessTop(BodySpec body) {
		return body.coreHalfWidth() * (1 + WEIGHTLESS_FADE);
	}

	/** Whether a place is in or just round a body's hollow core, where too little pulls to count ({@link #weightlessTop}). */
	public static boolean inCore(Level level, double x, double y, double z) {
		if (!UniverseDimension.is(level)) {
			return false;
		}

		return inCore(Universe.layout().frameAt(x, y, z), x, y, z);
	}

	/** {@link #inCore(Level, double, double, double)} for a place in this frame's map (or in none). */
	public static boolean inCore(@Nullable Frame frame, double x, double y, double z) {
		return frame != null && frame.isFace() && frame.body().hasSurface() && y - frame.transform().originY() < weightlessTop(frame.body())
				&& coreDistance(frame, x, y, z) < weightlessTop(frame.body());
	}

	/** The multiple at a place: that of the body whose face map it is in, none at all in weightless places (an asteroid cluster), 1 anywhere else. */
	public static double factorAt(Level level, double x, double z) {
		if (!UniverseDimension.is(level)) {
			return 1;
		}

		Frame frame = Universe.layout().groundFrameAt(x, z);
		if (frame != null && frame.isWeightless()) {
			return 0;
		}

		return frame == null || !frame.isFace() || !frame.body().hasSurface() ? 1 : factor(frame.body());
	}

	/**
	 * How hard loose bits that are only drawn (particles, such as the chips off a broken block) fall at
	 * a place, as a multiple of the game's own. On and over a body's faces it is that body's pull
	 * ({@link #factorAt}), less with height as orbital motion takes over. In space and in weightless
	 * places it is nothing: there everything near the player falls along with them, or floats, so to
	 * their eyes the bits drift off in straight lines.
	 */
	public static double looseFactorAt(Level level, double x, double y, double z) {
		if (!UniverseDimension.is(level)) {
			return 1;
		}

		// Between the stars, as in space.
		return Interstellar.isIn(x, y, z) ? 0 : looseFactorIn(Universe.layout().frameAt(x, y, z), x, y, z);
	}

	/** {@link #looseFactorAt} for a place in this frame's map (or in none, the gaps between maps). */
	public static double looseFactorIn(@Nullable Frame frame, double x, double y, double z) {
		if (frame == null) {
			return 1;
		}

		if (!frame.isFace()) {
			return 0;
		}

		BodySpec body = frame.body();
		Vector3d p = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		return (body.hasSurface() ? factor(body) : 1) * (1 - GravityField.blend(body, p.x, p.y, p.z));
	}
}
