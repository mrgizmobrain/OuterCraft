package dev.outercraft.universe;

import java.util.Locale;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;

/**
 * The time of day at any place, worked out from where the star really is.
 *
 * <p>The result is in the game's own day ticks (0 to 24000: 0 sunrise, 6000 noon, 12000 sunset, 18000
 * midnight), so everything the game ties to its day (sky color, light, burning zombies, villagers'
 * routine, sleeping) can be read off at the right moment for each place. Days come from bodies
 * turning ({@link Spin}): a day is the time from one sunrise to the next, a little longer than one
 * turn, since the body also moves on round the star in the meantime. A moon keeps one face to its
 * planet, so its day is its month.
 *
 * <p>Noon is when the star is highest over a place. Bodies turn about their cube's diagonal, so each
 * face's noon comes a sixth of a day after the one before, and the star then stands about 55 degrees
 * high.
 */
public final class SolarTime {
	public static final int DAY = 24000;
	public static final int SUNRISE = 0;
	public static final int NOON = 6000;
	public static final int SUNSET = 12000;
	public static final int MIDNIGHT = 18000;

	private SolarTime() {
	}

	/** Which way the star is from a body, as a unit vector in space's axes; zero for the star itself. */
	public static Vector3d sunDirection(Universe universe, BodySpec body, double t, Vector3d out) {
		universe.stateOf(body, t, out, null);
		double length = out.length();
		return length > 0 ? out.div(-length) : out.zero();
	}

	/** Which way the star is from a body, in the body's own axes, as it has turned by time t; zero for the star itself. */
	public static Vector3d sunInBody(Universe universe, BodySpec body, double t, Vector3d out) {
		return body.spin().toBody(sunDirection(universe, body, t, out), t, out);
	}

	/**
	 * Which way is "up" for the time of day, in body axes, at body-relative position {@code (bx, by, bz)}.
	 * On a face it is the face's own up, turning toward the star high above the ground in step with
	 * gravity turning toward the center. In space, where the sky is black and nothing shades you, it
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
	 * with the star in direction {@code sun}, both in the body's axes. It is the angle round the spin
	 * axis from the place's noon to the star, counted the way the star crosses the sky: against the
	 * body's turn.
	 */
	public static double dayTicks(Vector3dc up, Vector3dc sun) {
		Vector3dc k = Spin.AXIS;
		Vector3d u = new Vector3d(k).mul(-up.dot(k)).add(up);
		Vector3d s = new Vector3d(k).mul(-sun.dot(k)).add(sun);

		if (u.lengthSquared() < 1e-12 || s.lengthSquared() < 1e-12) {
			return NOON;
		}

		double angle = Math.atan2(-k.dot(u.cross(s, new Vector3d())), u.dot(s));
		return wrap(NOON + angle / (2 * Math.PI) * DAY);
	}

	/** The time of day at body-relative position {@code (bx, by, bz)} on {@code face} (null for the body's space), at universe time t. */
	public static double dayTicks(Universe universe, BodySpec body, CubeFace face, double bx, double by, double bz, double t) {
		Vector3d sun = sunInBody(universe, body, t, new Vector3d());
		return dayTicks(up(body, face, bx, by, bz, sun, new Vector3d()), sun);
	}

	/**
	 * How many universe ticks one day takes on a body, sunrise to sunrise: one turn against the star,
	 * which drifts across the sky the other way as the body's planet goes round it. Infinite for the
	 * star and for anything that does not turn faster than that.
	 */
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

		if (body.isStar() || planet.orbit() == null || star == null) {
			return Double.POSITIVE_INFINITY;
		}

		double drift = 2 * Math.PI / planet.orbit().period(GravityField.mu(star));
		double rate = body.spin().rate() - drift;
		return rate > 0 ? 2 * Math.PI / rate : Double.POSITIVE_INFINITY;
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

		double left = wrap(target - dayTicks(universe, body, face, bx, by, bz, t));

		if (left == 0) {
			return 0;
		}

		// The day does not run evenly: orbits are slightly oval, and a moon is close enough to its planet,
		// compared with the star, that the star seems to slow down and speed up over its month. So step
		// through the day until the time asked for has gone by, then narrow down on the moment. Time of
		// day only ever runs forward, so the first moment found is the next one.
		double step = length / 48, before = 0;

		for (int i = 0; i < 64; i++) {
			double after = before + step;
			double remaining = wrap(target - dayTicks(universe, body, face, bx, by, bz, t + after));

			if (remaining > left) {
				for (int j = 0; j < 40; j++) {
					double middle = (before + after) / 2;

					if (wrap(target - dayTicks(universe, body, face, bx, by, bz, t + middle)) > left) {
						after = middle;
					} else {
						before = middle;
					}
				}

				return after;
			}

			before = after;
			left = remaining;
		}

		return Double.POSITIVE_INFINITY;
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
		return String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60);
	}
}
