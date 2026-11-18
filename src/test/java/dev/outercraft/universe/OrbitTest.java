package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

class OrbitTest {
	private static final double MU = 68540;

	@Test
	void aCircleKeepsItsRadiusAndSpeed() {
		Orbit circle = new Orbit(0, 10000, 0, 0, 0.7, 1.1, 2.0);
		Vector3d p = new Vector3d(), v = new Vector3d();

		for (double t = 0; t < 30000; t += 997) {
			circle.stateAt(MU, t, p, v);
			assertEquals(10000, p.length(), 1e-6);
			assertEquals(Math.sqrt(MU / 10000), v.length(), 1e-9);
			assertEquals(0, p.dot(Ecliptic.NORMAL), 1e-6, "an orbit with no tilt of its own stays in the system's plane");
			assertEquals(0, p.dot(v), 1e-6, "on a circle, speed is always square to the radius");
		}
	}

	@Test
	void anEllipseFollowsKeplersLaws() {
		Orbit ellipse = new Orbit(0, 8000, 0.3, 0.2, 0.4, 1.3, 0.5);
		Vector3d p = new Vector3d(), v = new Vector3d(), h0 = null;
		double min = Double.MAX_VALUE, max = 0;

		for (double t = 0; t < ellipse.period(MU); t += 50) {
			ellipse.stateAt(MU, t, p, v);
			min = Math.min(min, p.length());
			max = Math.max(max, p.length());
			// Energy (vis-viva) and angular momentum are the same everywhere on the orbit.
			assertEquals(MU * (2 / p.length() - 1 / 8000.0), v.lengthSquared(), 1e-9);
			Vector3d h = p.cross(v, new Vector3d());

			if (h0 == null) {
				h0 = h;
			}

			assertEquals(0, h.distance(h0), 1e-6 * h0.length());
		}

		assertEquals(ellipse.periapsis(), min, 1);
		assertEquals(ellipse.apoapsis(), max, 1);
		// Tilted by 0.2 radians from the system's plane.
		assertEquals(Math.cos(0.2), h0.dot(Ecliptic.NORMAL) / h0.length(), 1e-9);
	}

	@Test
	void velocityIsHowFastThePositionChanges() {
		Orbit orbit = new Orbit(0, 1250, 0.2, 0.05, 1, 2, 3);
		Vector3d before = new Vector3d(), after = new Vector3d(), v = new Vector3d();

		for (double t = 0; t < 20000; t += 1234) {
			orbit.stateAt(381.7, t - 0.5, before, null);
			orbit.stateAt(381.7, t + 0.5, after, null);
			orbit.stateAt(381.7, t, null, v);
			assertEquals(0, after.sub(before).distance(v), 1e-4);
		}
	}

	@Test
	void afterOneLapEverythingIsBackWhereItStarted() {
		Orbit orbit = new Orbit(0, 5000, 0.1, 0.1, 2, 3, 4);
		Vector3d a = new Vector3d(), b = new Vector3d();
		orbit.stateAt(MU, 123, a, null);
		orbit.stateAt(MU, 123 + orbit.period(MU), b, null);
		assertEquals(0, a.distance(b), 1e-6);
	}

	@Test
	void openOrbitsAreRefused() {
		assertThrows(IllegalArgumentException.class, () -> new Orbit(0, 100, 1.0, 0, 0, 0, 0));
		assertThrows(IllegalArgumentException.class, () -> new Orbit(0, -5, 0, 0, 0, 0, 0));
		assertTrue(Orbit.eccentricAnomaly(1, 0) == 1);
	}
}
