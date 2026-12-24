package dev.outercraft.math;

/**
 * Seeded 3D gradient noise (Ken Perlin's "improved noise").
 *
 * <p>OuterCraft carries its own noise instead of using Minecraft's so that a planet looks the same
 * on every game version, and so the client can regenerate distant terrain from just a seed without
 * needing server-side world generation data.
 *
 * <p>Because it is sampled in 3D at points on a planet's surface, the result is continuous across
 * cube edges, which is what makes neighboring faces' terrain line up.
 */
public final class Noise3 {
	/**
	 * The sixteen gradients (toward the middles of a cube's edges, four of them twice), four numbers each, the last unused. To pick them
	 * by asking which it is took most of the time the noise took: a processor can't foresee which it will be (2026-12-23: 84
	 * nanoseconds a sample at places apart from each other, and by this table 15, with the very same numbers).
	 */
	private static final double[] GRADIENTS = new double[64];

	static {
		for (int hash = 0; hash < 16; hash++) {
			GRADIENTS[4 * hash] = grad(hash, 1, 0, 0);
			GRADIENTS[4 * hash + 1] = grad(hash, 0, 1, 0);
			GRADIENTS[4 * hash + 2] = grad(hash, 0, 0, 1);
		}
	}

	private final int[] perm = new int[512];

	public Noise3(long seed) {
		int[] p = new int[256];

		for (int i = 0; i < 256; i++) {
			p[i] = i;
		}

		// Fisher-Yates shuffle driven by SplitMix64, so the table depends only on the seed.
		long state = seed;

		for (int i = 255; i > 0; i--) {
			state += 0x9E3779B97F4A7C15L;
			long z = state;
			z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
			z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
			z ^= z >>> 31;
			int j = (int) Long.remainderUnsigned(z, i + 1);
			int tmp = p[i];
			p[i] = p[j];
			p[j] = tmp;
		}

		for (int i = 0; i < 512; i++) {
			perm[i] = p[i & 255];
		}
	}

	/** Smooth noise in roughly [-1, 1]; exactly 0 at integer lattice points. */
	public double sample(double x, double y, double z) {
		int xf = fastFloor(x), yf = fastFloor(y), zf = fastFloor(z);
		int xi = xf & 255, yi = yf & 255, zi = zf & 255;
		x -= xf;
		y -= yf;
		z -= zf;
		double u = fade(x), v = fade(y), w = fade(z);

		int a = perm[xi] + yi, aa = perm[a] + zi, ab = perm[a + 1] + zi;
		int b = perm[xi + 1] + yi, ba = perm[b] + zi, bb = perm[b + 1] + zi;
		double x1 = x - 1, y1 = y - 1, z1 = z - 1;

		return lerp(w,
				lerp(v,
						lerp(u, slope(perm[aa], x, y, z), slope(perm[ba], x1, y, z)),
						lerp(u, slope(perm[ab], x, y1, z), slope(perm[bb], x1, y1, z))),
				lerp(v,
						lerp(u, slope(perm[aa + 1], x, y, z1), slope(perm[ba + 1], x1, y, z1)),
						lerp(u, slope(perm[ab + 1], x, y1, z1), slope(perm[bb + 1], x1, y1, z1))));
	}

	/**
	 * Several layers of noise added together ("fractal Brownian motion"): each layer has twice the
	 * detail and half the strength of the one before. Result is normalized to roughly [-1, 1].
	 */
	public double fbm(double x, double y, double z, int octaves) {
		double sum = 0, amplitude = 1, total = 0;

		for (int i = 0; i < octaves; i++) {
			// Offset each layer so their lattice zeros do not all coincide at the origin.
			sum += amplitude * sample(x + i * 31.7, y + i * 17.3, z + i * 23.9);
			total += amplitude;
			amplitude *= 0.5;
			x *= 2;
			y *= 2;
			z *= 2;
		}

		return sum / total;
	}

	private static int fastFloor(double v) {
		int i = (int) v;
		return v < i ? i - 1 : i;
	}

	private static double fade(double t) {
		return t * t * t * (t * (t * 6 - 15) + 10);
	}

	private static double lerp(double t, double a, double b) {
		return a + t * (b - a);
	}

	/** {@link #grad} by the table. (Of the three products one is 0 and two are the numbers themselves, so nothing is rounded.) */
	private static double slope(int hash, double x, double y, double z) {
		int h = (hash & 15) * 4;
		return GRADIENTS[h] * x + GRADIENTS[h + 1] * y + GRADIENTS[h + 2] * z;
	}

	private static double grad(int hash, double x, double y, double z) {
		int h = hash & 15;
		double u = h < 8 ? x : y;
		double v = h < 4 ? y : (h == 12 || h == 14) ? x : z;
		return ((h & 1) == 0 ? u : -u) + ((h & 2) == 0 ? v : -v);
	}
}
