package dev.outercraft.physics;

import net.minecraft.world.level.Level;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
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

	/** The multiple at a place: that of the body whose face map it is in, 1 anywhere else. */
	public static double factorAt(Level level, double x, double z) {
		if (!UniverseDimension.is(level)) {
			return 1;
		}

		Frame frame = Universe.layout().frameAt(x, z);
		return frame == null || frame.isSpace() || !frame.body().hasSurface() ? 1 : factor(frame.body());
	}
}
