package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class SpinTest {
	private static final Spin SPIN = new Spin(2 * Math.PI / 24000, 0.7);

	@Test
	void theAxisStaysPutAndEverythingElseGoesRound() {
		Vector3d axis = new Vector3d(Spin.AXIS);
		assertEquals(0, SPIN.toSpace(axis, 5000, new Vector3d()).distance(axis), 1e-12);

		// A quarter of a turn later, a point on the "equator" has moved a quarter of the way round, counter-clockwise seen from the axis's tip.
		Vector3d equator = new Vector3d(1, -1, 0).normalize();
		Vector3d now = SPIN.toSpace(equator, 0, new Vector3d());
		Vector3d later = SPIN.toSpace(equator, 6000, new Vector3d());
		assertEquals(0, now.dot(later), 1e-9);
		assertEquals(1, new Vector3d(now).cross(later).dot(Spin.AXIS), 1e-9);
	}

	@Test
	void toBodyUndoesToSpaceAndTheMatrixAgrees() {
		Vector3d v = new Vector3d(3, -7, 2);

		for (double t = -1e6; t < 1e7; t += 123457) {
			Vector3d space = SPIN.toSpace(v, t, new Vector3d());
			assertEquals(0, SPIN.toBody(space, t, new Vector3d()).distance(v), 1e-9);
			assertEquals(0, SPIN.toSpace(t, new Matrix3d()).transform(new Vector3d(v)).distance(space), 1e-9);
		}
	}

	@Test
	void theGroundMovesAsFastAsTheTurnCarriesIt() {
		// Over one tick, a point fixed to the body moves by its ground velocity (to first order).
		Vector3d p = new Vector3d(200, 50, -120);
		double t = 777;
		Vector3d a = SPIN.toSpace(p, t, new Vector3d()), b = SPIN.toSpace(p, t + 1, new Vector3d());
		Vector3d expected = SPIN.groundVelocity(SPIN.toSpace(p, t + 0.5, new Vector3d()), new Vector3d());
		assertEquals(0, b.sub(a).distance(expected), 1e-6);
	}

	@Test
	void aDayIsSunriseToSunrise() {
		double orbitRate = 2 * Math.PI / 720000;
		Spin spin = Spin.forDay(24000, orbitRate, 0);
		// Against the star, which drifts the other way at the orbit's rate, a turn takes exactly a day.
		assertEquals(24000, 2 * Math.PI / (spin.rate() - orbitRate), 1e-6);
		assertEquals(2 * Math.PI / spin.rate(), spin.period(), 1e-9);
	}
}
