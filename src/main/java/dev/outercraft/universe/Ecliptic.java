package dev.outercraft.universe;

import org.joml.Matrix3d;
import org.joml.Matrix3dc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The plane the solar system lies in, and which way it is tilted against the bodies' axes.
 *
 * <p>Bodies turn about their cube's diagonal (1, 1, 1) ({@link Spin}). If the orbits lay level (in the
 * game's x-z plane), the star's noon height would swing through the year, with weeks of endless day
 * or night on the faces round the diagonal's ends. The whole system is instead tilted so that the
 * plane's "up" is that same diagonal: seen from any body, the star then passes above and below the
 * horizon of all six faces alike, rising to about 55 degrees at noon, with day and night each half
 * of the day. In real terms every body has the same 55-degree axial tilt to its own equator, and none
 * to its orbit, so there are no seasons.
 */
public final class Ecliptic {
	/** The direction from which every orbit (with no tilt of its own) looks counter-clockwise. */
	public static final Vector3dc NORMAL = new Vector3d(1, 1, 1).normalize();

	/** Turns the level plane (y up) onto the tilted one: the smallest turn that takes +y to {@link #NORMAL}. */
	private static final Matrix3dc TILT = new Matrix3d().rotation(new Quaterniond().rotationTo(new Vector3d(0, 1, 0), NORMAL));

	private Ecliptic() {
	}

	/** Turns a vector worked out with the system lying level onto the tilted system, in place. */
	public static Vector3d tilt(Vector3d v) {
		return TILT.transform(v);
	}
}
