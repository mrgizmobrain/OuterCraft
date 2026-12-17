package dev.outercraft.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Light bent exactly round a black hole (asked for on 2026-12-16), against numbers worked out on their own. */
class LightBendingTest {
	/** The game's black holes' mass, in blocks: their horizon is 6 blocks across... 2M = 6. */
	private static final double M = 3;

	@Test
	void shadowsAreAsBigAsTheyAre() {
		assertEquals(14.27, Math.toDegrees(LightBending.shadowAngle(60 / M)), 0.02);
		assertEquals(1.78, Math.toDegrees(LightBending.shadowAngle(500 / M)), 0.01);
		assertEquals(27.7, Math.toDegrees(LightBending.shadowAngle(30 / M)), 0.1);
	}

	@Test
	void ringsAreWhereStraightBehindIsSeen() {
		assertEquals(29.83, Math.toDegrees(ring(60 / M)), 0.05);
		assertEquals(9.38, Math.toDegrees(ring(500 / M)), 0.03);
		assertEquals(44.9, Math.toDegrees(ring(30 / M)), 0.15);
	}

	@Test
	void bendsHardNearTheShadow() {
		double r = 60 / M, shadow = LightBending.shadowAngle(r);
		double[][] expected = {{1.1, 119.5}, {1.3, 70}, {1.6, 46}, {2, 32}, {3, 18}, {5, 9.0}};

		for (double[] e : expected) {
			double theta = e[0] * shadow;
			double bend = Math.toDegrees(theta - LightBending.sourceAngle(r, theta));
			assertEquals(e[1], bend, e[1] * 0.03 + 0.3, "bent at " + e[0] + " shadows out");
		}

		// Light seen just outside the shadow has gone all the way round.
		assertTrue(Math.toDegrees(1.02 * shadow - LightBending.sourceAngle(r, 1.02 * shadow)) > 195);
		assertTrue(Double.isNaN(LightBending.sourceAngle(r, 0.99 * shadow)), "in the shadow");
	}

	@Test
	void farOutItIsTheWeakBending() {
		double r = 1e7, b = 2000, theta = Math.asin(b * Math.sqrt(1 - 2 / r) / r);
		double bend = theta - LightBending.sourceAngle(r, theta);
		assertEquals(4 / b, bend, 0.02 * 4 / b);
		// Looking away from it, and straight across, light is barely bent.
		assertEquals(Math.PI, LightBending.sourceAngle(r, Math.PI), 1e-9);
		assertEquals(Math.PI / 2, LightBending.sourceAngle(r, Math.PI / 2), 1e-5);
	}

	@Test
	void theTableGoesOnSmoothly() {
		double r = 60 / M, span = 1.5;
		float[] table = LightBending.table(r, span, 16, 512);

		for (int i = 1; i < table.length; i++) {
			assertTrue(table[i] >= table[i - 1] - 1e-4, "seen farther out, from farther round: " + i);
		}

		assertEquals(LightBending.sourceAngle(r, LightBending.shadowAngle(r) + span), table[511], 1e-6);
	}

	@Test
	void theViewGoesOnThroughTheHorizon() {
		// Falling in, nothing jumps as one crosses it: the dark round the middle, and where light seen across came from.
		assertEquals(LightBending.shadowAngle(2.0001), LightBending.shadowAngle(1.9999), 1e-3);

		for (double theta : new double[] {2.0, 2.5, 3.0}) {
			assertEquals(LightBending.sourceAngle(2.0001, theta), LightBending.sourceAngle(1.9999, theta), 2e-3, "seen at " + theta);
		}

		// Nor where falling takes over from keeping still.
		assertEquals(LightBending.shadowAngle(LightBending.STILL_FROM - 1e-6), LightBending.shadowAngle(LightBending.STILL_FROM + 1e-6), 1e-4);
	}

	@Test
	void withinTheDarkGrowsAndTheUniverseShrinksBehind() {
		double last = 0;

		for (double r : new double[] {1.9, 1.5, 1.0, 0.5, 0.2}) {
			double dark = LightBending.shadowAngle(r);
			assertTrue(dark > last, "darker round the middle, deeper in: " + r + " " + dark);
			assertTrue(dark < Math.PI, "something still seen behind: " + r);
			last = dark;
			// Seen straight back out, straight out; and just past the dark, light from far round.
			assertEquals(Math.PI, LightBending.sourceAngle(r, Math.PI), 1e-6);
			assertTrue(Double.isNaN(LightBending.sourceAngle(r, dark * 0.99)), "in the dark: " + r);
			assertTrue(!Double.isNaN(LightBending.sourceAngle(r, dark + 0.01)), "seen just past it: " + r);
		}

		// The source angles go on smoothly past the dark, from far round to straight out.
		double r = 1.2, dark = LightBending.shadowAngle(r);
		float[] table = LightBending.table(r, Math.PI - dark, 16, 512);

		for (int i = 1; i < table.length; i++) {
			assertTrue(table[i] >= table[i - 1] - 1e-4, "seen farther out, from farther round: " + i);
		}
	}

	/** Where something straight behind the black hole is seen, from r off. */
	private static double ring(double r) {
		double low = LightBending.shadowAngle(r) * 1.0001, high = Math.PI / 2;

		for (int i = 0; i < 80; i++) {
			double mid = (low + high) / 2;

			if (LightBending.sourceAngle(r, mid) < 0) {
				low = mid;
			} else {
				high = mid;
			}
		}

		return low;
	}
}
