package dev.outercraft.universe;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;

/**
 * The time of day at any place, worked out from where the star really is.
 *
 * <p>The result is in the game's own day ticks (0 to 24000: 0 sunrise, 6000 noon, 12000 sunset, 18000
 * midnight), so everything the game ties to its day (sky colour, light, burning zombies, villagers'
 * routine, sleeping) can be read off at the right moment for each place. A face's day is the time
 * its body takes to go round the star once: bodies do not spin.
 *
 * <p>Noon is when the star is highest over a place. With the system tilted (see {@link Ecliptic}),
 * each face's noon comes a sixth of a year after the one before, and the star then stands about 55
 * degrees high.
 */
public final class SolarTime {
	public static final int DAY = 24000;
	public static final int SUNRISE = 0;
	public static final int NOON = 6000;
	public static final int SUNSET = 12000;
	public static final int MIDNIGHT = 18000;

	private SolarTime() {
	}

	/** Which way the star is from a body, as a unit vector in the bodies' shared axes; zero for the star itself. */
	public static Vector3d sunDirection(Universe universe, BodySpec body, double t, Vector3d out) {
		universe.stateOf(body, t, out, null);
		double length = out.length();
		return length > 0 ? out.div(-length) : out.zero();
	}

	/**
	 * Which way is "up" for the time of day, in body axes, at body-relative position {@code (bx, by, bz)}.
	 * On a face it is the face's own up, turning towards the star high above the ground in step with
	 * gravity turning towards the centre. In space, where the sky is black and nothing shades you, it
	 * is always noon: up is straight at the star.
	 */
	public static Vector3d up(BodySpec body, CubeFace face, double bx, double by, double bz, Vector3dc sun, Vector3d out) {
		if (face == null || sun.lengthSquared() == 0) {
			return out.set(sun);
		}

		double blend = GravityField.blend(body, bx, by, bz);
		out.set(face.normalX(), face.normalY(), face.normalZ()).mul(1 - blend).fma(blend, sun);
		double length = out.length();
		return length > 1e-6 ? out.div(length) : out.set(sun);
	}

	/**
	 * The time of day, 0 (inclusive) to {@link #DAY} (exclusive), for a place whose up is {@code up},
	 * with the star in direction {@code sun}. It is the angle round the system's axis from the place's
	 * noon to the star, so it runs evenly through the body's year.
	 */
	public static double dayTicks(Vector3dc up, Vector3dc sun) {
		Vector3dc k = Ecliptic.NORMAL;
		Vector3d u = new Vector3d(k).mul(-up.dot(k)).add(up);
		Vector3d s = new Vector3d(k).mul(-sun.dot(k)).add(sun);

		if (u.lengthSquared() < 1e-12 || s.lengthSquared() < 1e-12) {
			return NOON;
		}

		// Signed angle from the place's noon direction to the star, counted the way bodies go round.
		double angle = Math.atan2(k.dot(u.cross(s, new Vector3d())), u.dot(s));
		return wrap(NOON + angle / (2 * Math.PI) * DAY);
	}

	/** The time of day at body-relative position {@code (bx, by, bz)} on {@code face} (null for the body's space), at universe time t. */
	public static double dayTicks(Universe universe, BodySpec body, CubeFace face, double bx, double by, double bz, double t) {
		Vector3d sun = sunDirection(universe, body, t, new Vector3d());
		return dayTicks(up(body, face, bx, by, bz, sun, new Vector3d()), sun);
	}

	/** How many universe ticks one day takes on a body: the year of the planet it is (or whose moon it is). */
	public static double dayLength(Universe universe, BodySpec body) {
		BodySpec planet = body;

		while (planet.orbit() != null) {
			BodySpec parent = universe.parent(planet);

			if (parent == null || parent.isStar()) {
				break;
			}

			planet = parent;
		}

		BodySpec star = universe.parent(planet);
		return planet.orbit() == null || star == null ? Double.POSITIVE_INFINITY : planet.orbit().period(GravityField.mu(star));
	}

	/**
	 * Universe ticks from time t until it is next {@code target} o'clock (in day ticks) at a place,
	 * 0 if it is that time now. Infinite where the time of day never changes (space, the star).
	 */
	public static double ticksUntil(Universe universe, BodySpec body, CubeFace face, double bx, double by, double bz, double t, double target) {
		double length = dayLength(universe, body);

		if (face == null || !Double.isFinite(length)) {
			return Double.POSITIVE_INFINITY;
		}

		double perTick = DAY / length;
		double wait = wrap(target - dayTicks(universe, body, face, bx, by, bz, t)) / perTick;

		// The day does not run quite evenly (slightly oval orbits, a moon's own orbit); home in on the moment.
		for (int i = 0; i < 4; i++) {
			double error = signed(target - dayTicks(universe, body, face, bx, by, bz, t + wait));
			wait += error / perTick;
		}

		return Math.max(0, wait);
	}

	/** Brings a time of day into 0 (inclusive) to {@link #DAY} (exclusive). */
	public static double wrap(double ticks) {
		double wrapped = ticks - DAY * Math.floor(ticks / DAY);
		return wrapped >= DAY ? 0 : wrapped;
	}

	/** A difference of times of day brought into -DAY/2 to DAY/2. */
	public static double signed(double ticks) {
		double wrapped = wrap(ticks + DAY / 2.0) - DAY / 2.0;
		return wrapped;
	}

	/** Whether the star is up at a given time of day (between sunrise and sunset). */
	public static boolean isDay(double dayTicks) {
		return dayTicks < SUNSET;
	}

	/** A time of day as a 24-hour clock, sunrise being 06:00. */
	public static String clock(double dayTicks) {
		int minutes = (int) Math.floor(wrap(dayTicks + 6000) / 1000 * 60);
		return String.format(java.util.Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60);
	}
}
