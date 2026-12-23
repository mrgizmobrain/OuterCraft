package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.DoubleUnaryOperator;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;

/**
 * Eclipses: how much of the star other bodies hide, seen from a place, and how much of a body lies in
 * another's shadow.
 *
 * <p>Bodies are cubes, but here they count as balls whose outline has the area a cube's outline has on
 * average ({@link #ROUNDNESS} times the half-width). Every body turns about the same axis and is seen
 * from within the plane the bodies go round in, so its outline never strays far from that.
 *
 * <p>Seen from Cradle, Pebble looks about a third wider than Lantern, enough to cover even the star's
 * corners: when its shadow falls on Cradle, a track about a third of a face wide sees a total eclipse
 * and a few hundred blocks round it a partial one. Seen from Pebble, Cradle covers the star for longer,
 * and Pebble passing through Cradle's shadow is a lunar eclipse seen from Cradle. Pebble's orbit is
 * tilted a little, so this happens only in some months. Twin planets hide the star from each other every
 * day for some days, in two seasons a year ({@link TwinPlanets}).
 *
 * <p>Daylight dims as the star is hidden ({@link #darkness}), so a total eclipse is as dark as night:
 * monsters come out and stop burning until it is over. Everything here works in space's fixed axes,
 * with positions relative to the star.
 */
public final class Eclipses {
	/** A cube's outline, averaged over every direction, has the area of a disk this many half-widths in radius. */
	public static final double ROUNDNESS = Math.sqrt(6 / Math.PI);

	/** Below this share of the star hidden (or of a body shaded), {@link #next} does not count it as an eclipse. */
	static final double NOTICEABLE = 0.01;

	/** How far apart {@link #next} looks, in ticks: eclipses are seen for a good deal longer than this. */
	private static final double SEARCH_STEP = 40;

	/** No eclipse is followed for longer than this, in ticks (a day at the slowest). */
	private static final double LONGEST = 48000;

	/** Shadows on a body are averaged over its middle and a ring this far out (as a share of its radius), weighted as equal areas. */
	private static final double RING = 0.74;
	private static final int RING_POINTS = 6;

	/** The share of a body's shadow that a planet's air turns red (light bent round the planet, as on our Moon). */
	private static final double REDDENING = 1;

	/**
	 * Where every body is at one moment (relative to the star at the root of the system, in space's
	 * axes), each body's star, and for each body the others that might hide the star from anywhere on or
	 * near it.
	 */
	private record Snapshot(Universe universe, double t, @Nullable Vector3d[] positions, int[] stars, int[][] candidates) {
	}

	private static final int KEPT = 4;
	private static final AtomicReferenceArray<Snapshot> SNAPSHOTS = new AtomicReferenceArray<>(KEPT);
	private static final AtomicInteger NEXT_SLOT = new AtomicInteger();

	/** How much of a body is in another's shadow: {@code hidden} is the share of the star it gets none of, {@code red} the part of that coming through a planet's air. */
	public record Shadow(double hidden, double red) {
		public static final Shadow NONE = new Shadow(0, 0);
	}

	public enum Kind {
		/** The star hidden. */
		SOLAR,
		/** A body in the sky in another's shadow. */
		LUNAR
	}

	/**
	 * An eclipse seen from one place.
	 *
	 * @param kind what is seen
	 * @param by the body in front of the star (solar), or casting the shadow (lunar)
	 * @param of the star (solar), or the body in shadow (lunar)
	 * @param start when it is first seen; for one already under way, the time the search started
	 * @param peak when the most is hidden
	 * @param end when it is last seen
	 * @param greatest the share of the star hidden (solar), or of the body shaded (lunar), at the peak
	 * @param totalFrom when it becomes total, NaN if it never does (the peak is then the middle of totality)
	 * @param totalTo when it stops being total, NaN if it never is
	 * @param underWay whether it had already begun when the search started
	 */
	public record Eclipse(Kind kind, BodySpec by, BodySpec of, double start, double peak, double end, double greatest, double totalFrom, double totalTo,
			boolean underWay) {
		public boolean total() {
			return greatest >= TOTAL;
		}
	}

	/** At least this share hidden counts as total. */
	public static final double TOTAL = 0.999;

	private Eclipses() {
	}

	/** The radius of the ball a body counts as here. */
	public static double radius(BodySpec body) {
		return ROUNDNESS * body.halfWidth();
	}

	/** How dark an eclipse makes the day, from 0 (not at all) to 1 (as dark as night): hardly at all until most of the star is gone, as the eye barely notices a partial eclipse. */
	public static double darkness(double hidden) {
		double h = Math.clamp(hidden, 0, 1);
		return h * h * h;
	}

	/**
	 * The share of a disk of angular radius {@code a} covered by a disk of angular radius {@code b}
	 * whose center is {@code d} away (radians; flat geometry, fine for disks this small).
	 */
	public static double overlap(double a, double b, double d) {
		if (a <= 0 || b <= 0 || d >= a + b) {
			return 0;
		}

		if (d <= b - a) {
			return 1;
		}

		if (d <= a - b) {
			return b * b / (a * a);
		}

		// Two circular segments: the half-angles each circle's part of the lens subtends at its center.
		double alpha = Math.acos(Math.clamp((d * d + a * a - b * b) / (2 * d * a), -1, 1));
		double beta = Math.acos(Math.clamp((d * d + b * b - a * a) / (2 * d * b), -1, 1));
		double area = a * a * (alpha - Math.sin(alpha) * Math.cos(alpha)) + b * b * (beta - Math.sin(beta) * Math.cos(beta));
		return Math.clamp(area / (Math.PI * a * a), 0, 1);
	}

	/**
	 * The share of the star a body hides, seen from a point.
	 *
	 * @param toStar from the point to the star's center
	 * @param toBody from the point to the body's center
	 */
	public static double hiddenBy(Vector3dc toStar, double starRadius, Vector3dc toBody, double bodyRadius) {
		double ds = toStar.length(), db = toBody.length();

		// From inside either ball, or with the body beyond the star, nothing is hidden this way.
		if (db <= bodyRadius || ds <= starRadius || db >= ds) {
			return 0;
		}

		double a = Math.asin(starRadius / ds), b = Math.asin(bodyRadius / db);
		return overlap(a, b, angle(toStar, toBody));
	}

	/** The angle between two directions, precise even when tiny. */
	static double angle(Vector3dc u, Vector3dc v) {
		return Math.atan2(u.cross(v, new Vector3d()).length(), u.dot(v));
	}

	/** The star a body (eventually) goes round, or the body itself for a star. */
	private static BodySpec starOf(Universe universe, BodySpec body) {
		BodySpec b = body;

		while (b.orbit() != null) {
			BodySpec parent = universe.parent(b);

			if (parent == null) {
				break;
			}

			b = parent;
		}

		return b;
	}

	// --- Snapshots ---------------------------------------------------------------------------------

	private static Snapshot snapshot(Universe universe, double t) {
		// To a quarter of a tick: a client asks at every frame's moment, and made again every frame (some thousand a
		// second) it was a tenth of a frame's work; in a quarter tick nothing moves far enough to show (the
		// performance pass, round 2, 2026-12-19). The server asks at whole ticks, which this leaves as they are.
		t = Math.floor(t * 4) / 4;

		for (int i = 0; i < KEPT; i++) {
			Snapshot kept = SNAPSHOTS.get(i);

			if (kept != null && kept.universe() == universe && kept.t() == t) {
				return kept;
			}
		}

		Snapshot made = build(universe, t);
		SNAPSHOTS.set(Math.floorMod(NEXT_SLOT.getAndIncrement(), KEPT), made);
		return made;
	}

	/** Everything at time t, with each body's candidates narrowed down to those anywhere near the star as seen from within its ceiling. */
	private static Snapshot build(Universe universe, double t) {
		List<BodySpec> bodies = universe.bodies();
		int n = bodies.size();
		Vector3d[] positions = new Vector3d[n];
		int[] stars = new int[n];

		for (int i = 0; i < n; i++) {
			positions[i] = new Vector3d();
			universe.stateOf(bodies.get(i), t, positions[i], null);
			stars[i] = starOf(universe, bodies.get(i)).index();
		}

		int[][] candidates = new int[n][];
		Vector3d toStar = new Vector3d(), toOther = new Vector3d();

		for (BodySpec observer : bodies) {
			BodySpec star = bodies.get(stars[observer.index()]);
			List<Integer> found = new ArrayList<>();

			if (star != observer) {
				Vector3d at = positions[observer.index()];
				double reach = observer.ceilingRadius();
				positions[star.index()].sub(at, toStar);
				double ds = toStar.length();

				for (BodySpec other : bodies) {
					if (other == observer || other.isStar()) {
						continue;
					}

					positions[other.index()].sub(at, toOther);
					double db = toOther.length(), r = radius(other);
					double near = db - reach;

					if (near <= r) {
						found.add(other.index());
						continue;
					}

					if (near >= ds + reach) {
						continue;
					}

					// From anywhere within the ceiling, the body and the star each look a little bigger and
					// shift a little; allow for both.
					double slack = Math.atan(r / near) + Math.atan(reach / near) + Math.atan((radius(star) + reach) / Math.max(ds - reach, 1));

					if (angle(toStar, toOther) < slack) {
						found.add(other.index());
					}
				}
			}

			candidates[observer.index()] = found.stream().mapToInt(Integer::intValue).toArray();
		}

		return new Snapshot(universe, t, positions, stars, candidates);
	}

	/** Only the given bodies at time t, each a candidate for every other: what {@link #next} needs, quickly. */
	private static Snapshot buildAmong(Universe universe, List<BodySpec> among, double t) {
		int n = universe.bodies().size();
		Vector3d[] positions = new Vector3d[n];
		int[] stars = new int[n];
		int[][] candidates = new int[n][];

		for (BodySpec body : among) {
			positions[body.index()] = new Vector3d();
			universe.stateOf(body, t, positions[body.index()], null);
			stars[body.index()] = starOf(universe, body).index();
			int[] others = new int[among.size()];
			int count = 0;

			for (BodySpec other : among) {
				if (other != body && !other.isStar()) {
					others[count++] = other.index();
				}
			}

			candidates[body.index()] = Arrays.copyOf(others, count);
		}

		return new Snapshot(universe, t, positions, stars, candidates);
	}

	/** The share of the star hidden from a point {@code offset} from a body's center (space's axes). */
	private static double hidden(Snapshot s, BodySpec body, Vector3dc offset) {
		int[] candidates = s.candidates()[body.index()];

		if (candidates == null || candidates.length == 0) {
			return 0;
		}

		BodySpec star = s.universe().bodies().get(s.stars()[body.index()]);
		Vector3d at = new Vector3d(s.positions()[body.index()]).add(offset);
		Vector3d toStar = new Vector3d(s.positions()[star.index()]).sub(at), toBody = new Vector3d();
		double sum = 0;

		for (int c : candidates) {
			s.positions()[c].sub(at, toBody);
			sum += hiddenBy(toStar, radius(star), toBody, radius(s.universe().bodies().get(c)));
		}

		return Math.min(1, sum);
	}

	/** {@link #shadowOn(Universe, BodySpec, double)} from a snapshot. */
	private static Shadow shadowOn(Snapshot s, BodySpec body) {
		int[] candidates = s.candidates()[body.index()];

		if (body.isStar() || candidates == null || candidates.length == 0) {
			return Shadow.NONE;
		}

		Universe universe = s.universe();
		BodySpec star = universe.bodies().get(s.stars()[body.index()]);
		Vector3d at = s.positions()[body.index()];
		Vector3d toStar = new Vector3d(s.positions()[star.index()]).sub(at);

		// The disk of the body facing the star: its middle and a ring round it.
		Vector3d u = perpendicular(toStar, new Vector3d()), w = new Vector3d(toStar).normalize().cross(u);
		double r = radius(body) * RING, hidden = 0, red = 0, weight = 1.0 / (RING_POINTS + 1);
		Vector3d offset = new Vector3d(), point = new Vector3d(), toPoint = new Vector3d(), toBody = new Vector3d();

		for (int p = 0; p <= RING_POINTS; p++) {
			if (p == 0) {
				offset.zero();
			} else {
				double angle = 2 * Math.PI * p / RING_POINTS;
				offset.set(u).mul(r * Math.cos(angle)).fma(r * Math.sin(angle), w);
			}

			at.add(offset, point);
			s.positions()[star.index()].sub(point, toPoint);
			double here = 0, redHere = 0;

			for (int c : candidates) {
				BodySpec other = universe.bodies().get(c);
				s.positions()[c].sub(point, toBody);
				double h = hiddenBy(toPoint, radius(star), toBody, radius(other));
				here += h;

				if (other.kind() == BodySpec.Kind.PLANET) {
					redHere += h;
				}
			}

			hidden += weight * Math.min(1, here);
			red += weight * Math.min(1, redHere) * REDDENING;
		}

		return new Shadow(Math.min(1, hidden), Math.min(hidden, red));
	}

	/** A unit vector square to {@code v}. */
	private static Vector3d perpendicular(Vector3dc v, Vector3d out) {
		Vector3d n = new Vector3d(v).normalize();
		Vector3d seed = Math.abs(n.x) < 0.9 ? new Vector3d(1, 0, 0) : new Vector3d(0, 1, 0);
		return n.cross(seed, out).normalize();
	}

	// --- What the rest of the game asks --------------------------------------------------------------

	/** The share of the star (0 to 1) other bodies hide from a point {@code offset} from a body's center, in space's axes, at time t. */
	public static double hidden(Universe universe, BodySpec body, Vector3dc offset, double t) {
		return hidden(snapshot(universe.own(body), t), body, offset);
	}

	/**
	 * The share of the star hidden at a place in the universe dimension, by its world coordinates: on
	 * and over a body's faces only. In space it is always day ({@link SolarTime}), and nothing there
	 * needs daylight.
	 */
	public static double hiddenAt(Universe universe, double x, double y, double z, double t) {
		Frame frame = universe.frameAt(x, y, z);

		if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
			return 0;
		}

		Snapshot s = snapshot(universe.own(frame.body()), t);
		int[] candidates = s.candidates()[frame.body().index()];

		if (candidates == null || candidates.length == 0) {
			return 0;
		}

		return hidden(s, frame.body(), frame.plotToSpace(new Vector3d(x, y, z), t, new Vector3d()));
	}

	/**
	 * How much of a body lies in other bodies' shadows at time t, for drawing it from afar: the share of
	 * the star hidden, averaged over the side facing it. A moon passing through its planet's shadow goes
	 * dark and red; a moon's shadow is only a spot on its planet, so dims it a little.
	 */
	public static Shadow shadowOn(Universe universe, BodySpec body, double t) {
		return shadowOn(snapshot(universe.own(body), t), body);
	}

	/**
	 * Where the middle of one body's shadow falls on another at time t: the first point of {@code onto}'s
	 * cube (in its own axes, as it has turned by then) on the line from the star's center through
	 * {@code by}'s center. Null if that line misses it, or {@code by} is not between it and the star.
	 */
	public static @Nullable Vector3d shadowCenter(Universe universe, BodySpec by, BodySpec onto, double t) {
		BodySpec star = starOf(universe, by);
		Vector3d s = new Vector3d(), b = new Vector3d(), o = new Vector3d();
		universe.stateOf(star, t, s, null);
		universe.stateOf(by, t, b, null);
		universe.stateOf(onto, t, o, null);
		Vector3d direction = onto.spin().toBody(new Vector3d(b).sub(s).normalize(), t, new Vector3d());
		Vector3d origin = onto.spin().toBody(new Vector3d(b).sub(o), t, new Vector3d());
		double h = onto.halfWidth(), enter = 0, leave = Double.POSITIVE_INFINITY;

		for (int axis = 0; axis < 3; axis++) {
			double p = origin.get(axis), d = direction.get(axis);

			if (Math.abs(d) < 1e-12) {
				if (Math.abs(p) > h) {
					return null;
				}

				continue;
			}

			double near = (-h - p) / d, far = (h - p) / d;
			enter = Math.max(enter, Math.min(near, far));
			leave = Math.min(leave, Math.max(near, far));
		}

		return enter <= leave && enter > 0 ? origin.fma(enter, direction) : null;
	}

	// --- Finding the next one ------------------------------------------------------------------------

	/**
	 * The next eclipse seen from a place on a face of a body, or the one under way: the star partly
	 * hidden while it is up, or a moon of the same planet (or, from a moon, the planet or another moon; from
	 * a twin planet, its twin) partly in shadow while it is in the sky. Looks up to {@code within} ticks ahead
	 * of {@code t}.
	 *
	 * @param inBody the place, in the body's own axes
	 * @return the eclipse, or null if there is none that soon
	 */
	public static @Nullable Eclipse next(Universe in, BodySpec body, CubeFace face, Vector3dc inBody, double t, double within) {
		if (body.isStar()) {
			return null;
		}

		Universe universe = in.own(body);

		BodySpec star = starOf(universe, body);
		BodySpec planet = universe.aroundStar(body);
		List<BodySpec> among = new ArrayList<>();
		among.add(star);
		among.add(planet);
		among.addAll(universe.children(planet));
		Vector3dc up = new Vector3d(face.normalX(), face.normalY(), face.normalZ());

		// What is seen: the star's share hidden while it is up (index -1), and each other body's share shaded while it is up.
		List<BodySpec> shaded = among.stream().filter(b -> b != body && !b.isStar()).toList();

		for (double u = t; u <= t + within; u += SEARCH_STEP) {
			Snapshot s = buildAmong(universe, among, u);
			double best = seen(s, body, up, inBody, star, -1, shaded, u);
			int which = -1;

			for (int i = 0; i < shaded.size(); i++) {
				double seen = seen(s, body, up, inBody, star, i, shaded, u);

				if (seen > best) {
					best = seen;
					which = i;
				}
			}

			if (best >= NOTICEABLE) {
				int chosen = which;
				DoubleUnaryOperator seen = v -> seen(buildAmong(universe, among, v), body, up, inBody, star, chosen, shaded, v);
				return refine(universe, body, inBody, among, which < 0 ? Kind.SOLAR : Kind.LUNAR, which < 0 ? star : shaded.get(which), seen, t, u);
			}
		}

		return null;
	}

	/** At time u, seen from the place: the share of the star hidden ({@code which} -1), or of {@code shaded[which]} shaded; 0 while it is below the horizon. */
	private static double seen(Snapshot s, BodySpec body, Vector3dc up, Vector3dc inBody, BodySpec star, int which, List<BodySpec> shaded, double u) {
		Vector3d offset = body.spin().toSpace(inBody, u, new Vector3d());
		BodySpec target = which < 0 ? star : shaded.get(which);
		Vector3d toTarget = new Vector3d(s.positions()[target.index()]).sub(s.positions()[body.index()]).sub(offset);

		if (!above(body, up, toTarget, u)) {
			return 0;
		}

		return which < 0 ? hidden(s, body, offset) : shadowOn(s, target).hidden();
	}

	/** Whether a direction (space's axes) is above the horizon of a face whose up is {@code up} (the body's axes). */
	private static boolean above(BodySpec body, Vector3dc up, Vector3dc direction, double u) {
		return body.spin().toSpace(up, u, new Vector3d()).dot(direction) > 0;
	}

	/** Narrows an eclipse found at {@code found} down to its start, peak and end. */
	private static Eclipse refine(Universe universe, BodySpec body, Vector3dc inBody, List<BodySpec> among, Kind kind, BodySpec of, DoubleUnaryOperator seen,
			double searchStart, double found) {
		// Back to before it began (or to the start of the search), then narrow down on the first moment.
		double before = found;
		boolean underWay = false;

		while (seen.applyAsDouble(before) > 0) {
			if (before <= searchStart) {
				underWay = true;
				break;
			}

			before = Math.max(searchStart, before - SEARCH_STEP);
		}

		double start = underWay ? searchStart : edge(seen, 0, before, Math.min(found, before + SEARCH_STEP));
		double after = found;

		while (seen.applyAsDouble(after) > 0 && after < found + LONGEST) {
			after += SEARCH_STEP;
		}

		double end = edge(seen, 0, after, Math.max(found, after - SEARCH_STEP));

		// The peak: the best of a fine sweep, then a golden-section search round it.
		int samples = 64;
		double bestAt = start, best = -1, spacing = (end - start) / samples;

		for (int i = 0; i <= samples; i++) {
			double u = start + i * spacing, v = seen.applyAsDouble(u);

			if (v > best) {
				best = v;
				bestAt = u;
			}
		}

		double lo = Math.max(start, bestAt - spacing), hi = Math.min(end, bestAt + spacing);
		double ratio = (Math.sqrt(5) - 1) / 2;

		for (int i = 0; i < 40 && hi - lo > 1e-3; i++) {
			double m1 = hi - ratio * (hi - lo), m2 = lo + ratio * (hi - lo);

			if (seen.applyAsDouble(m1) < seen.applyAsDouble(m2)) {
				lo = m1;
			} else {
				hi = m2;
			}
		}

		double peak = (lo + hi) / 2;
		double greatest = seen.applyAsDouble(peak);

		if (best > greatest) {
			peak = bestAt;
			greatest = best;
		}

		// A total one has no single peak: take the middle of totality.
		double totalFrom = Double.NaN, totalTo = Double.NaN;

		if (greatest >= TOTAL) {
			totalFrom = seen.applyAsDouble(start) >= TOTAL ? start : edge(seen, TOTAL, start, peak);
			totalTo = seen.applyAsDouble(end) >= TOTAL ? end : edge(seen, TOTAL, end, peak);
			peak = (totalFrom + totalTo) / 2;
			greatest = Math.max(TOTAL, seen.applyAsDouble(peak));
		}

		return new Eclipse(kind, mainCause(universe, body, inBody, among, kind, of, peak), of, start, peak, end, greatest, totalFrom, totalTo, underWay);
	}

	/** Between a time when less than {@code level} is seen (or nothing, for 0) and one when it is, the moment it changes. */
	private static double edge(DoubleUnaryOperator seen, double level, double nothing, double something) {
		for (int i = 0; i < 40; i++) {
			double middle = (nothing + something) / 2;
			double here = seen.applyAsDouble(middle);

			if (level > 0 ? here >= level : here > 0) {
				something = middle;
			} else {
				nothing = middle;
			}
		}

		return (nothing + something) / 2;
	}

	/** The body doing the most hiding at the peak: in front of the star (solar), or casting the shadow (lunar). */
	private static BodySpec mainCause(Universe universe, BodySpec body, Vector3dc inBody, List<BodySpec> among, Kind kind, BodySpec of, double peak) {
		Snapshot s = buildAmong(universe, among, peak);
		BodySpec star = universe.bodies().get(s.stars()[body.index()]);
		BodySpec viewer = kind == Kind.SOLAR ? body : of;
		Vector3d at = new Vector3d(s.positions()[viewer.index()]);

		if (kind == Kind.SOLAR) {
			at.add(body.spin().toSpace(inBody, peak, new Vector3d()));
		}

		Vector3d toStar = new Vector3d(s.positions()[star.index()]).sub(at), toOther = new Vector3d();
		BodySpec cause = among.stream().filter(b -> b != viewer && !b.isStar()).findFirst().orElse(body);
		double most = -1;

		for (BodySpec other : among) {
			if (other == viewer || other.isStar()) {
				continue;
			}

			s.positions()[other.index()].sub(at, toOther);
			double h = hiddenBy(toStar, radius(star), toOther, radius(other));

			if (h > most) {
				most = h;
				cause = other;
			}
		}

		return cause;
	}
}
