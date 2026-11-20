package dev.outercraft.universe;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * How a body turns about its own axis. Every body turns about its cube's diagonal (1, 1, 1), which is
 * also the system's tilted axis ({@link Ecliptic#NORMAL}), so the star stands about 55 degrees high
 * at noon on every face, as it did before bodies turned.
 *
 * <p>A body's blocks are fixed in its own axes (its face maps never change). The space round it
 * keeps fixed axes, shared by every body's space, in which orbits and flight are worked out. This
 * says how the first are turned in the second at any moment: by {@link #angle} about the diagonal,
 * counter-clockwise seen from the end it points to, the way bodies go round the star.
 *
 * @param rate radians per tick
 * @param phase angle at time 0, in radians
 */
public record Spin(double rate, double phase) {
	/** Not turning at all: for tests and tools that only care about a body's shape. */
	public static final Spin NONE = new Spin(0, 0);

	/** The spin axis, in the body's axes and in space's alike: the one direction a turn about it leaves alone. */
	public static final Vector3dc AXIS = Ecliptic.NORMAL;

	public Spin {
		if (!Double.isFinite(rate) || !Double.isFinite(phase)) {
			throw new IllegalArgumentException("Not a spin: rate " + rate + ", phase " + phase);
		}
	}

	/**
	 * A planet whose day, sunrise to sunrise, lasts {@code dayTicks}, going round the star at
	 * {@code orbitRate} radians a tick. It turns the same way it goes round, a little faster than once a
	 * day: the star drifts the other way across its sky by the orbit's rate.
	 */
	public static Spin forDay(double dayTicks, double orbitRate, double phase) {
		return new Spin(2 * Math.PI / dayTicks + orbitRate, phase);
	}

	/** How far the body has turned at time {@code t} (ticks), in radians. */
	public double angle(double t) {
		return phase + rate * t;
	}

	/** Ticks one turn takes, measured against the stars; infinite if it does not turn. */
	public double period() {
		return rate == 0 ? Double.POSITIVE_INFINITY : 2 * Math.PI / Math.abs(rate);
	}

	/** A direction (or position from the center) in the body's axes, in space's axes at time {@code t}. Arguments may alias. */
	public Vector3d toSpace(Vector3dc body, double t, Vector3d out) {
		return turn(body, angle(t), out);
	}

	/** A direction (or position from the center) in space's axes, in the body's axes at time {@code t}. Arguments may alias. */
	public Vector3d toBody(Vector3dc space, double t, Vector3d out) {
		return turn(space, -angle(t), out);
	}

	/** The turn taking directions in the body's axes to space's axes at time {@code t}. */
	public Matrix3d toSpace(double t, Matrix3d out) {
		return out.rotation(angle(t), AXIS.x(), AXIS.y(), AXIS.z());
	}

	/**
	 * How fast the ground at {@code position} (from the center) moves because the body turns, in
	 * blocks per tick: the turning rate about the axis, crossed with the position. Works the same in the
	 * body's axes and in space's (the axis is the same in both). Arguments may alias.
	 */
	public Vector3d groundVelocity(Vector3dc position, Vector3d out) {
		double x = position.x(), y = position.y(), z = position.z();
		double kx = AXIS.x() * rate, ky = AXIS.y() * rate, kz = AXIS.z() * rate;
		return out.set(ky * z - kz * y, kz * x - kx * z, kx * y - ky * x);
	}

	/** Turns a vector about {@link #AXIS} by {@code angle} radians (Rodrigues' formula). Arguments may alias. */
	private static Vector3d turn(Vector3dc v, double angle, Vector3d out) {
		if (angle == 0) {
			return out.set(v);
		}

		double cos = Math.cos(angle), sin = Math.sin(angle);
		double kx = AXIS.x(), ky = AXIS.y(), kz = AXIS.z();
		double x = v.x(), y = v.y(), z = v.z();
		double along = (kx * x + ky * y + kz * z) * (1 - cos);
		return out.set(x * cos + (ky * z - kz * y) * sin + kx * along,
				y * cos + (kz * x - kx * z) * sin + ky * along,
				z * cos + (kx * y - ky * x) * sin + kz * along);
	}
}
