package dev.outercraft.universe;

import java.util.Random;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EclipsesTest {
	private static final Universe UNIVERSE = Universe.forSeed(20261117L, 1.5);
	private static final BodySpec CRADLE = UNIVERSE.home(), PEBBLE = UNIVERSE.body(SystemGenerator.HOME_MOON), LANTERN = UNIVERSE.star();

	@Test
	void disksCoverAllPartOrNoneOfTheStar() {
		assertEquals(1, Eclipses.overlap(0.01, 0.012, 0), 1e-12, "a bigger disk right in front hides it all");
		assertEquals(1, Eclipses.overlap(0.01, 0.012, 0.0019), 1e-12, "and still does a little off the middle");
		assertEquals(0.25, Eclipses.overlap(0.01, 0.005, 0.002), 1e-12, "a smaller one inside it hides its own area");
		assertEquals((2 * Math.PI / 3 - Math.sqrt(3) / 2) / Math.PI, Eclipses.overlap(0.01, 0.01, 0.01), 1e-9, "two equal disks a radius apart");
		assertEquals(0, Eclipses.overlap(0.01, 0.012, 0.0221), 1e-12, "a disk well to the side hides nothing");

		// The share hidden only grows as a body moves toward the middle.
		double last = 0;

		for (double d = 0.03; d >= 0; d -= 0.0005) {
			double hidden = Eclipses.overlap(0.01, 0.012, d);
			assertTrue(hidden >= last - 1e-12, "less hidden nearer the middle at " + d);
			last = hidden;
		}
	}

	@Test
	void aBodyBetweenUsAndTheStarHidesIt() {
		Vector3d toStar = new Vector3d(30000, 0, 0);
		assertEquals(1, Eclipses.hiddenBy(toStar, 400, new Vector3d(7500, 0, 0), 130), 1e-12, "right between");
		assertEquals(1, Eclipses.hiddenBy(toStar, 400, new Vector3d(7500, 0, 25), 130), 1e-12, "or a little off the line");
		double part = Eclipses.hiddenBy(toStar, 400, new Vector3d(7500, 0, 60), 130);
		assertTrue(part > 0.2 && part < 1, "a little to the side it hides part: " + part);
		assertEquals(0, Eclipses.hiddenBy(toStar, 400, new Vector3d(7500, 0, 400), 130), 1e-12, "well to the side");
		assertEquals(0, Eclipses.hiddenBy(toStar, 400, new Vector3d(40000, 0, 0), 130), 1e-12, "behind the star");
		assertEquals(0, Eclipses.hiddenBy(toStar, 400, new Vector3d(-7500, 0, 0), 130), 1e-12, "behind us");
	}

	@Test
	void pebbleLooksBigEnoughToCoverLanternAtEverySize() {
		for (double scale : WorldScale.STEPS) {
			Universe universe = Universe.forSeed(20261117L, scale);
			BodySpec cradle = universe.home(), pebble = universe.body(SystemGenerator.HOME_MOON), lantern = universe.star();
			// Pebble at its farthest, seen from Cradle's middle; Lantern at its nearest, seen from Cradle's surface.
			double pebbleSize = Eclipses.radius(pebble) / pebble.orbit().apoapsis();
			double lanternSize = Eclipses.radius(lantern) / (cradle.orbit().periapsis() - Math.sqrt(3) * cradle.halfWidth());
			// Enough to spare that Pebble's outline covers even the star's corners.
			assertTrue(pebbleSize > 1.15 * lanternSize, "at " + scale + "x Pebble looks " + pebbleSize / lanternSize + " times as wide as Lantern");
		}
	}

	@Test
	void pebblesShadowBringsTotalEclipsesToCradle() {
		for (double scale : new double[] {1, 1.5}) {
			Universe universe = Universe.forSeed(20261117L, scale);
			BodySpec cradle = universe.home(), pebble = universe.body(SystemGenerator.HOME_MOON);
			double t = nextShadowOnCradle(universe, 0);
			Vector3d spot = Eclipses.shadowCenter(universe, pebble, cradle, t);
			assertNotNull(spot);
			assertEquals(cradle.halfWidth(), Math.max(Math.abs(spot.x), Math.max(Math.abs(spot.y), Math.abs(spot.z))), 1e-6, "on the cube's surface");

			// A block above the ground there, the star is entirely hidden.
			CubeFace face = CubeFace.owner(spot.x, spot.y, spot.z);
			Vector3d standing = new Vector3d(spot).add(face.normalX(), face.normalY(), face.normalZ());
			assertEquals(1, Eclipses.hidden(universe, cradle, cradle.spin().toSpace(standing, t, new Vector3d()), t), 1e-9, "at " + scale + "x");

			// The same asked by world coordinates.
			Vector3d plot = cradle.faceTransform(face).bodyToPlot(standing, new Vector3d());
			assertEquals(1, Eclipses.hiddenAt(universe, plot.x, plot.y, plot.z, t), 1e-9);
		}
	}

	@Test
	void narrowingDownTheBodiesMissesNothing() {
		double t0 = nextShadowOnCradle(UNIVERSE, 0);
		Random random = new Random(7);

		for (double t = t0 - 3000; t < t0 + 3000; t += 37) {
			for (int i = 0; i < 20; i++) {
				CubeFace face = CubeFace.values()[random.nextInt(6)];
				int h = CRADLE.halfWidth();
				Vector3d local = new Vector3d((random.nextDouble() * 2 - 1) * h, h + random.nextDouble() * 60, (random.nextDouble() * 2 - 1) * h);
				Vector3d inBody = new Vector3d(face.localToBody().applyX(local.x, local.y, local.z), face.localToBody().applyY(local.x, local.y, local.z),
						face.localToBody().applyZ(local.x, local.y, local.z));
				Vector3d offset = CRADLE.spin().toSpace(inBody, t, new Vector3d());
				assertEquals(everyBody(UNIVERSE, CRADLE, offset, t), Eclipses.hidden(UNIVERSE, CRADLE, offset, t), 1e-12, "at " + t);
			}
		}
	}

	@Test
	void theNextEclipseIsFoundWithItsStartPeakAndEnd() {
		double t0 = nextShadowOnCradle(UNIVERSE, 0);
		Vector3d spot = Eclipses.shadowCenter(UNIVERSE, PEBBLE, CRADLE, t0);
		CubeFace face = CubeFace.owner(spot.x, spot.y, spot.z);
		Vector3d standing = new Vector3d(spot).add(face.normalX(), face.normalY(), face.normalZ());

		Eclipses.Eclipse eclipse = Eclipses.next(UNIVERSE, CRADLE, face, standing, t0 - 4000, 10000);
		assertNotNull(eclipse);
		assertSame(Eclipses.Kind.SOLAR, eclipse.kind());
		assertSame(PEBBLE, eclipse.by());
		assertSame(LANTERN, eclipse.of());
		assertTrue(eclipse.total(), "right under the shadow's middle it is total");
		assertTrue(eclipse.start() < eclipse.totalFrom() && eclipse.totalFrom() <= t0 && t0 <= eclipse.totalTo() && eclipse.totalTo() < eclipse.end(),
				"partial, total, partial: " + eclipse);
		assertTrue(eclipse.end() - eclipse.start() > 800 && eclipse.end() - eclipse.start() < 6000, "seen for a minute or few: " + (eclipse.end() - eclipse.start()));
		assertTrue(eclipse.totalTo() - eclipse.totalFrom() > 100, "total for some seconds: " + (eclipse.totalTo() - eclipse.totalFrom()));

		Vector3d before = CRADLE.spin().toSpace(standing, eclipse.start() - 5, new Vector3d());
		assertEquals(0, Eclipses.hidden(UNIVERSE, CRADLE, before, eclipse.start() - 5), 1e-12, "nothing hidden just before it starts");
		Vector3d atPeak = CRADLE.spin().toSpace(standing, eclipse.peak(), new Vector3d());
		assertEquals(1, Eclipses.hidden(UNIVERSE, CRADLE, atPeak, eclipse.peak()), 1e-9);

		// Asked again partway through, it is the same one, under way.
		Eclipses.Eclipse again = Eclipses.next(UNIVERSE, CRADLE, face, standing, eclipse.peak(), 10000);
		assertNotNull(again);
		assertTrue(again.underWay());
		assertEquals(eclipse.end(), again.end(), 1);
	}

	@Test
	void pebbleGoesDarkAndRedInCradlesShadow() {
		double month = PEBBLE.orbit().period(GravityField.mu(CRADLE));
		double deepest = 0, red = 0, onCradle = 0;

		for (double t = 0; t < 12 * month; t += 100) {
			Eclipses.Shadow shadow = Eclipses.shadowOn(UNIVERSE, PEBBLE, t);

			if (shadow.hidden() > deepest) {
				deepest = shadow.hidden();
				red = shadow.red();
			}

			onCradle = Math.max(onCradle, Eclipses.shadowOn(UNIVERSE, CRADLE, t).hidden());
		}

		assertTrue(deepest >= Eclipses.TOTAL, "within a year Pebble passes right through Cradle's shadow: " + deepest);
		assertEquals(deepest, red, 1e-9, "Cradle's air reddens all of it");
		// Pebble's half-shadow reaches over most of the side of Cradle facing it, but its full shadow is only a spot.
		assertTrue(onCradle > 0.2 && onCradle < 0.8, "Pebble's shadow only dims Cradle: " + onCradle);
	}

	@Test
	void onlyDeepEclipsesDarkenTheDayMuch() {
		assertEquals(0, Eclipses.darkness(0), 1e-12);
		assertEquals(1, Eclipses.darkness(1), 1e-12);
		assertTrue(Eclipses.darkness(0.5) < 0.2);
		assertTrue(Eclipses.darkness(0.95) > 0.8);
	}

	/** The middle of the first stretch of time, from t on, when the middle of Pebble's shadow falls on Cradle. */
	static double nextShadowOnCradle(Universe universe, double t) {
		BodySpec cradle = universe.home(), pebble = universe.body(SystemGenerator.HOME_MOON);

		for (double u = t; u < t + 5e6; u += 50) {
			if (Eclipses.shadowCenter(universe, pebble, cradle, u) != null) {
				double last = u;

				while (Eclipses.shadowCenter(universe, pebble, cradle, last + 10) != null) {
					last += 10;
				}

				return (u + last) / 2;
			}
		}

		throw new AssertionError("Pebble's shadow never falls on Cradle");
	}

	/** The share of the star hidden, counting every body without narrowing anything down. */
	private static double everyBody(Universe universe, BodySpec body, Vector3d offset, double t) {
		Vector3d at = new Vector3d(), star = new Vector3d(), other = new Vector3d();
		universe.stateOf(body, t, at, null);
		at.add(offset);
		universe.stateOf(universe.star(), t, star, null);
		double sum = 0;

		for (BodySpec b : universe.bodies()) {
			if (b == body || b.isStar()) {
				continue;
			}

			universe.stateOf(b, t, other, null);
			sum += Eclipses.hiddenBy(new Vector3d(star).sub(at), Eclipses.radius(universe.star()), other.sub(at), Eclipses.radius(b));
		}

		return Math.min(1, sum);
	}
}
