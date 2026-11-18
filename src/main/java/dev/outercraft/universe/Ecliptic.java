package dev.outercraft.universe;

import org.joml.Matrix3d;
import org.joml.Matrix3dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The plane the solar system lies in, and which way it is tilted against the bodies' axes.
 *
 * <p>Bodies do not spin and all share the same axes, so a face's day comes only from its body going
 * round the star. If the orbits lay level (in the game's x-z plane), the star would circle the
 * horizon of every top and bottom face for ever and stand overhead at noon on the side faces. The
 * whole system is instead tilted so that the plane's "up" is the cube's diagonal (1, 1, 1): seen from
 * any body, the star then passes above and below the horizon of all six faces alike, rising to about
 * 55 degrees at noon, with day and night each half of the body's year. In real terms every body has
 * the same 55-degree axial tilt.
 */
public final class Ecliptic {
	/** The direction from which every orbit (with no tilt of its own) looks counter-clockwise. */
	public static final Vector3dc NORMAL = new Vector3d(1, 1, 1).normalize();

	/** Turns the level plane (y up) onto the tilted one: the smallest turn that takes +y to {@link #NORMAL}. */
	private static final Matrix3dc TILT = new Matrix3d().rotation(new org.joml.Quaterniond().rotationTo(new Vector3d(0, 1, 0), NORMAL));

	private Ecliptic() {
	}

	/** Turns a vector worked out with the system lying level onto the tilted system, in place. */
	public static Vector3d tilt(Vector3d v) {
		return TILT.transform(v);
	}
}
