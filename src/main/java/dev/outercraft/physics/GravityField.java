package dev.outercraft.physics;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Spin;
import dev.outercraft.universe.WorldScale;

/**
 * Gravity around a body, in the body's own coordinates and in blocks and game ticks. Pure math, so
 * client and server agree and orbits can be unit-tested.
 *
 * <p>Close to the ground the game's normal physics is left completely alone: straight down the face,
 * normal strength, normal air drag. High up, motion is purely orbital: gravity points at the body's
 * center, weakens with the square of the distance, and nothing slows you down. In between,
 * {@link #blend} says how far the change-over has gone.
 *
 * <p>Orbital gravity is far weaker than the game's surface gravity on purpose. A cube 256 blocks
 * wide with real-strength gravity would need about 60 blocks a second to stay in orbit; here a low
 * orbit takes about 20, which firework rockets can reach.
 */
public final class GravityField {
	/** Speed of a circular orbit at the ceiling of a body 128 blocks in half-width, in blocks per tick. */
	private static final double REFERENCE_ORBIT_SPEED = 1.0;

	private GravityField() {
	}

	/** How far the home planet is from the star, in blocks, at 1x (the world's size times this). */
	public static final double HOME_ORBIT_RADIUS = 20000;

	/**
	 * Ticks the home planet takes to go once round the star at 1x: 10 hours, thirty of its 20-minute
	 * days. In bigger worlds it takes √size as long.
	 */
	public static final double HOME_YEAR_TICKS = 720000;

	/** The star's gravitational parameter at 1x, which follows from the two numbers above. */
	public static final double STAR_MU = starMu(1);

	/**
	 * The star's gravitational parameter in a world of a given size: the home planet's orbit is
	 * {@code scale} times as wide and its year √scale times as long.
	 */
	public static double starMu(double scale) {
		return starMu(scale, 1);
	}

	/**
	 * The star's gravitational parameter in a world of a given size and orbit size
	 * ({@link WorldScale#ORBITS_DEFAULT}): the home planet's orbit {@code orbits} times as wide again, and
	 * its year as long as ever.
	 */
	public static double starMu(double scale, double orbits) {
		double year = HOME_YEAR_TICKS * WorldScale.speed(scale), radius = HOME_ORBIT_RADIUS * scale * orbits;
		return Math.pow(2 * Math.PI / year, 2) * Math.pow(radius, 3);
	}

	/**
	 * The pull a body of this kind and size usually has, in blocks³ per tick²: for a planet or moon,
	 * what gives a circular orbit skimming its ceiling a set speed (about 1 block a tick at Cradle's
	 * size, √size times faster in bigger worlds, as for a bigger planet with the same surface gravity);
	 * for a star, the home star's.
	 */
	public static double usualMu(BodySpec.Kind kind, int halfWidth, double scale) {
		if (kind == BodySpec.Kind.STAR) {
			return starMu(scale);
		}

		double v = REFERENCE_ORBIT_SPEED * WorldScale.speed(scale) * Math.clamp(Math.sqrt(halfWidth / (128.0 * scale)), 0.5, 1.5);
		return v * v * BodySpec.ceilingRadius(halfWidth);
	}

	/** Speed of a circular orbit skimming the ceiling, in blocks per tick. */
	public static double lowOrbitSpeed(BodySpec body) {
		return Math.sqrt(body.mu() / body.ceilingRadius());
	}

	/** The body's gravitational parameter: acceleration times distance squared, in blocks³ per tick². */
	public static double mu(BodySpec body) {
		return body.mu();
	}

	/** Height above the nominal surface of the cube (not of a sphere): how far outside the cube a point is. */
	public static double altitude(BodySpec body, double bx, double by, double bz) {
		return CubeFace.height(bx, by, bz) - body.halfWidth();
	}

	/**
	 * How orbital the physics is at a point: 0 within {@link BodySpec#blendStartRadius()} of the center
	 * (the game's own physics, untouched), 1 at and beyond the ceiling (pure orbital motion), smooth in
	 * between.
	 */
	public static double blend(BodySpec body, double bx, double by, double bz) {
		double start = body.blendStartRadius();
		double distance = Math.sqrt(bx * bx + by * by + bz * bz);
		double t = Math.clamp((distance - start) / (body.ceilingRadius() - start), 0, 1);
		return t * t * (3 - 2 * t);
	}

	/** Orbital gravity at a point: toward the center, inverse-square. Blocks per tick². Arguments may alias. */
	public static Vector3d acceleration(BodySpec body, Vector3dc position, Vector3d out) {
		return position.mul(pull(body, position.lengthSquared()), out);
	}

	/**
	 * Acceleration per block of distance from the center, toward it: inverse-square outside the body,
	 * but inside it (closer than its half-width) falling off evenly to nothing at the center, as inside
	 * a solid ball. Without that, anything that fell into the star would be flung out at absurd speed
	 * on passing its center.
	 */
	private static double pull(BodySpec body, double r2) {
		double r = Math.sqrt(r2), surface = body.halfWidth();
		return r < surface ? -mu(body) / (surface * surface * surface) : -mu(body) / (r2 * r);
	}

	/**
	 * Adds to {@code acceleration} the pushes that something moving freely seems to feel when watched
	 * from the ground of a turning body (all in the body's own axes): sideways, for its speed over the
	 * ground (Coriolis), and outward from the axis (centrifugal). Nothing really pushes; the ground
	 * turns under it. Returns {@code acceleration}.
	 */
	public static Vector3d addTurningPushes(Spin spin, Vector3dc position, Vector3dc velocity, Vector3d acceleration) {
		Vector3d sideways = spin.groundVelocity(velocity, new Vector3d()).mul(2);
		Vector3d outward = spin.groundVelocity(spin.groundVelocity(position, new Vector3d()), new Vector3d());
		return acceleration.sub(sideways).sub(outward);
	}

	/** Speed that keeps a circular orbit at the given distance from the center, in blocks per tick. */
	public static double circularSpeed(BodySpec body, double radius) {
		return Math.sqrt(mu(body) / radius);
	}

	/** Ticks one lap of a circular orbit takes at the given distance from the center. */
	public static double period(BodySpec body, double radius) {
		return 2 * Math.PI * radius / circularSpeed(body, radius);
	}

	/**
	 * Advances free flight by one tick, updating both vectors in place: first the speed, then the
	 * position using the new speed. Done in this order the small per-tick errors cancel out over a
	 * lap, so an orbit keeps its shape instead of slowly spiraling.
	 */
	public static void step(BodySpec body, Vector3d position, Vector3d velocity) {
		velocity.fma(pull(body, position.lengthSquared()), position);
		position.add(velocity);
	}
}
