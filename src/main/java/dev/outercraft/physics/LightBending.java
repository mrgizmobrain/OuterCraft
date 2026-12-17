package dev.outercraft.physics;

/**
 * How a black hole bends light, exactly (asked for on 2026-12-16: "is the current black hole light bending
 * mathematically accurate to the real world and if not could it be done cheaply?", and all four fixes chosen): light
 * round a Schwarzschild black hole, seen by someone keeping still near it. Lengths are in units of its mass M
 * (G = c = 1), so its horizon is at 2 and its photon sphere at 3; the game's black holes have their horizon 6 blocks
 * across (the Nether's, and the galaxy's center as it is drawn), so M is 3 blocks.
 *
 * <p>Seen at an angle {@code theta} from the black hole by someone keeping still {@code r} from it, light has the
 * impact parameter {@code b = r sin(theta) / sqrt(1 - 2/r)}; it came out of the black hole's shadow (it is captured,
 * followed back) if {@code b <= sqrt(27)}. Otherwise it came from far off at {@link #sourceAngle}: with
 * {@code f(u) = 1/b² - u² + 2u³} ({@code u = 1/r}), the angle it went round on the way is the integral of
 * {@code du / sqrt(f)} from where it is seen out to where it comes nearest, and from there out to far off (or,
 * seen heading away from the black hole, straight out).
 *
 * <p>Near it and within its horizon (asked for on 2026-12-17: past the event horizon the view goes on, the universe seen
 * from inside), no one can keep still: there the camera is taken to be falling in, as from rest far off (the "rain"
 * frame, at {@code sqrt(2/r)} of light's speed as someone keeping still there would see it), which goes on through the
 * horizon. Out from {@link #FALLING_FROM} to {@link #STILL_FROM} it is blended from that to keeping still, by how fast
 * it is falling; what it sees is turned by its speed (aberration) from what someone keeping still there sees. Within
 * the horizon, light seen at an angle {@code theta} from the middle has {@code b = r sin(theta) / (1 - sqrt(2/r)
 * cos(theta))}: none comes from nearer the middle than one is, so where that is not positive, or b is past critical
 * (light that would have had to come out of the horizon), it is dark; the rest fell in from far off, and is followed
 * back straight out. The dark grows as one falls, round the middle; the universe is seen shrinking behind.
 */
public final class LightBending {
	/** The impact parameter of light just grazing the photon sphere: less is captured. */
	public static final double CRITICAL = Math.sqrt(27);

	/** Gauss-Legendre nodes and weights on [-1, 1], 8 points. */
	private static final double[] NODES = {-0.9602898564975363, -0.7966664774136267, -0.5255324099163290, -0.1834346424956498,
			0.1834346424956498, 0.5255324099163290, 0.7966664774136267, 0.9602898564975363};
	private static final double[] WEIGHTS = {0.1012285362903763, 0.2223810344533745, 0.3137066458778873, 0.3626837833783620,
			0.3626837833783620, 0.3137066458778873, 0.2223810344533745, 0.1012285362903763};
	/** Panels of each integral, each half as wide as the next toward where light comes nearest (or is seen). */
	private static final int PANELS = 32;

	private LightBending() {
	}

	/** Within this far (in its mass) the camera falls as from rest far off; past {@link #STILL_FROM} it keeps still; between, blended. */
	public static final double FALLING_FROM = 4, STILL_FROM = 8;

	/**
	 * How fast the camera is taken to be falling in, {@code r} off, as a share of light's speed, as someone keeping still
	 * there sees it (outside the horizon); within it, {@code sqrt(2/r)}, more than 1, as the rain frame has it.
	 */
	public static double falling(double r) {
		double rain = Math.sqrt(2 / r);

		if (r <= FALLING_FROM) {
			return rain;
		}

		double t = Math.min(1, (r - FALLING_FROM) / (STILL_FROM - FALLING_FROM));
		return rain * (1 - t * t * (3 - 2 * t));
	}

	/**
	 * How far round the black hole its shadow reaches, seen from {@code r} off (radians): all that is dark round its
	 * middle, more than a quarter turn within its photon sphere, and within its horizon, as the camera falls.
	 */
	public static double shadowAngle(double r) {
		if (r <= 2) {
			// Within: b(theta), falling from infinity at acos(1/beta) to 0 at pi, past critical nearer the middle.
			double beta = Math.sqrt(2 / r), low = Math.acos(Math.min(1, 1 / beta)), high = Math.PI;

			for (int i = 0; i < 60; i++) {
				double mid = (low + high) / 2;

				if (insideImpact(r, beta, mid) > CRITICAL) {
					low = mid;
				} else {
					high = mid;
				}
			}

			return high;
		}

		double s = Math.min(1, CRITICAL * Math.sqrt(1 - 2 / r) / r);
		double still = r >= 3 ? Math.asin(s) : Math.PI - Math.asin(s);
		return seenFalling(still, falling(r));
	}

	/** The impact parameter of light seen {@code theta} from the black hole, from {@code r} off, by someone keeping still. */
	public static double impact(double r, double theta) {
		return r * Math.sin(theta) / Math.sqrt(1 - 2 / r);
	}

	/** Within the horizon: the impact parameter of light seen {@code theta} from the middle, falling at {@code beta}; infinite where none comes. */
	private static double insideImpact(double r, double beta, double theta) {
		double toward = 1 - beta * Math.cos(theta);
		return toward <= 0 ? Double.POSITIVE_INFINITY : r * Math.sin(theta) / toward;
	}

	/** An angle from the black hole seen by someone keeping still, as seen by someone falling in at {@code v} (share of light's) there. */
	private static double seenFalling(double still, double v) {
		double c = Math.cos(still);
		return Math.acos(Math.clamp((c + v) / (1 + v * c), -1, 1));
	}

	/** An angle from the black hole seen falling in at {@code v}, as seen by someone keeping still there. */
	private static double seenStill(double falling, double v) {
		double c = Math.cos(falling);
		return Math.acos(Math.clamp((c - v) / (1 - v * c), -1, 1));
	}

	/**
	 * Where light seen {@code theta} (radians) from the black hole, from {@code r} off, came from, far off: its angle
	 * from the black hole's direction, the same way round as {@code theta} (more than a half turn, or less than nothing,
	 * where it went round the black hole). NaN if it came out of the dark round its middle. As the camera sees it,
	 * falling in near it and within its horizon (see {@link #falling}).
	 */
	public static double sourceAngle(double r, double theta) {
		if (r <= 2) {
			double b = insideImpact(r, Math.sqrt(2 / r), theta);
			// Followed back, it goes straight out, from where it was seen: unless it would have had to come out of the horizon.
			return b >= CRITICAL ? Double.NaN : Math.PI - around(b, 1 / r, 0);
		}

		double v = falling(r);
		return stillSourceAngle(r, v > 0 ? seenStill(theta, v) : theta);
	}

	/** {@link #sourceAngle} for someone keeping still. */
	private static double stillSourceAngle(double r, double theta) {
		double b = impact(r, theta), u = 1 / r;

		if (theta <= Math.PI / 2) {
			// Followed back, in toward it: from where it came nearest, or out of the horizon.
			if (b <= CRITICAL || r <= 3) {
				return Double.NaN;
			}

			double nearest = Math.max(u, nearest(b));
			return Math.PI - (around(b, nearest, u) + around(b, nearest, 0));
		}

		// Heading away: straight out (within the photon sphere, past critical it turns back in, out of the horizon).
		// (Seen straight away from it, none at all.)
		if (r < 3 && b > CRITICAL) {
			return Double.NaN;
		}

		return b < 1e-12 ? Math.PI : Math.PI - around(b, u, 0);
	}

	/** Where light of impact parameter {@code b} (more than critical) comes nearest: the smallest positive root of f, as 1/r. */
	static double nearest(double b) {
		double low = 0, high = 1.0 / 3;

		for (int i = 0; i < 80; i++) {
			double mid = (low + high) / 2;

			if (f(b, mid) > 0) {
				low = mid;
			} else {
				high = mid;
			}
		}

		return low;
	}

	private static double f(double b, double u) {
		return 1 / (b * b) - u * u + 2 * u * u * u;
	}

	/**
	 * The integral of {@code du / sqrt(f)} from {@code from} to {@code top}, f being (nearly) 0 at {@code top}:
	 * with {@code u = top - w²}, that of {@code 2w dw / sqrt(f)}, which is finite there, in panels narrowing toward
	 * it (where light grazing the photon sphere goes round and round, all of it is close to there).
	 */
	private static double around(double b, double top, double from) {
		double width = Math.sqrt(Math.max(0, top - from));

		if (width == 0) {
			return 0;
		}

		double sum = 0, high = width;

		for (int panel = 0; panel < PANELS; panel++) {
			double low = panel == PANELS - 1 ? 0 : high / 2, half = (high - low) / 2, middle = (high + low) / 2;

			for (int i = 0; i < NODES.length; i++) {
				double w = middle + half * NODES[i], value = f(b, top - w * w);
				sum += WEIGHTS[i] * half * (value > 0 ? 2 * w / Math.sqrt(value) : 0);
			}

			high = low;
		}

		return sum;
	}

	/**
	 * A table of where light seen round the black hole came from ({@link #sourceAngle}), from {@code r} off: entry
	 * {@code i} of {@code n} is for {@code theta = shadow + span * exp(spacing * (i / (n - 1) - 1))}, so that they are
	 * closest at the shadow's edge, where light goes round more and more. (NaN would be in the shadow; none is.)
	 */
	public static float[] table(double r, double span, double spacing, int n) {
		double shadow = shadowAngle(r);
		float[] table = new float[n];

		for (int i = 0; i < n; i++) {
			double theta = shadow + span * Math.exp(spacing * ((double) i / (n - 1) - 1));
			table[i] = (float) sourceAngle(r, Math.min(Math.PI, theta));
		}

		return table;
	}
}
