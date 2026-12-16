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

	/** How far round the black hole its shadow reaches, seen from {@code r} off (radians). */
	public static double shadowAngle(double r) {
		return Math.asin(Math.min(1, CRITICAL * Math.sqrt(1 - 2 / r) / r));
	}

	/** The impact parameter of light seen {@code theta} from the black hole, from {@code r} off. */
	public static double impact(double r, double theta) {
		return r * Math.sin(theta) / Math.sqrt(1 - 2 / r);
	}

	/**
	 * Where light seen {@code theta} (radians) from the black hole, from {@code r} off (outside the photon sphere),
	 * came from, far off: its angle from the black hole's direction, the same way round as {@code theta} (more than a
	 * half turn, or less than nothing, where it went round the black hole). NaN if it came out of the shadow.
	 */
	public static double sourceAngle(double r, double theta) {
		double b = impact(r, theta), u = 1 / r;

		if (theta <= Math.PI / 2) {
			if (b <= CRITICAL) {
				return Double.NaN;
			}

			double nearest = Math.max(u, nearest(b));
			return Math.PI - (around(b, nearest, u) + around(b, nearest, 0));
		}

		// Heading away: straight out. (Seen straight away from it, none at all.)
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
