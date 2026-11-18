package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;

class SolarTimeTest {
	private static final Universe UNIVERSE = Universe.forSeed(20261117L);
	private static final BodySpec CRADLE = UNIVERSE.home();
	private static final BodySpec PEBBLE = UNIVERSE.body(SystemGenerator.HOME_MOON);

	/** How high the star stands over a face (sine of its elevation). */
	private static double elevation(BodySpec body, CubeFace face, double t) {
		Vector3d sun = SolarTime.sunDirection(UNIVERSE, body, t, new Vector3d());
		return face.normalX() * sun.x + face.normalY() * sun.y + face.normalZ() * sun.z;
	}

	/** A spot on the ground in the middle of a face, in body coordinates. */
	private static Vector3d ground(BodySpec body, CubeFace face) {
		return new Vector3d(face.normalX(), face.normalY(), face.normalZ()).mul(body.halfWidth());
	}

	private static double dayTicks(BodySpec body, CubeFace face, double t) {
		Vector3d p = ground(body, face);
		return SolarTime.dayTicks(UNIVERSE, body, face, p.x, p.y, p.z, t);
	}

	@Test
	void everyFaceOfEveryBodyGetsADayAndANight() {
		for (long seed : new long[] {0, 1, 42, 20261117L, -7}) {
			Universe universe = Universe.forSeed(seed);

			for (BodySpec body : universe.bodies()) {
				if (!body.hasSurface()) {
					continue;
				}

				double year = SolarTime.dayLength(universe, body);

				for (CubeFace face : CubeFace.values()) {
					double highest = -1, lowest = 1;
					int up = 0, samples = 720;

					for (int i = 0; i < samples; i++) {
						Vector3d sun = SolarTime.sunDirection(universe, body, i * year / samples, new Vector3d());
						double e = face.normalX() * sun.x + face.normalY() * sun.y + face.normalZ() * sun.z;
						highest = Math.max(highest, e);
						lowest = Math.min(lowest, e);
						up += e > 0 ? 1 : 0;
					}

					String where = "seed " + seed + ", " + body.name() + " " + face.friendlyName();
					// The star climbs to about 55 degrees (sine 0.82) and sinks as far below; never overhead, never only on the horizon.
					assertTrue(highest > 0.7 && highest < 0.9, where + ": highest " + highest);
					assertTrue(lowest < -0.7 && lowest > -0.9, where + ": lowest " + lowest);
					assertEquals(0.5, up / (double) samples, 0.06, where + ": share of the year with the star up");
				}
			}
		}
	}

	@Test
	void theClockSaysDayExactlyWhenTheStarIsUp() {
		double year = SolarTime.dayLength(UNIVERSE, CRADLE);

		for (BodySpec body : List.of(CRADLE, PEBBLE)) {
			for (CubeFace face : CubeFace.values()) {
				for (double t = 0; t < year; t += 97) {
					double ticks = dayTicks(body, face, t);
					double e = elevation(body, face, t);

					// Near sunrise and sunset the two may disagree by a little (slightly oval, slightly tilted orbits).
					if (ticks > 300 && ticks < SolarTime.SUNSET - 300) {
						assertTrue(e > 0, body.name() + " " + face.friendlyName() + " at " + ticks + " has the star at " + e);
					} else if (ticks > SolarTime.SUNSET + 300 && ticks < SolarTime.DAY - 300) {
						assertTrue(e < 0, body.name() + " " + face.friendlyName() + " at " + ticks + " has the star at " + e);
					}
				}
			}
		}
	}

	@Test
	void noonIsWhenTheStarIsHighest() {
		double year = SolarTime.dayLength(UNIVERSE, CRADLE);

		for (CubeFace face : CubeFace.values()) {
			double best = -2, bestTicks = -1;

			for (double t = 0; t < year; t += 10) {
				double e = elevation(CRADLE, face, t);

				if (e > best) {
					best = e;
					bestTicks = dayTicks(CRADLE, face, t);
				}
			}

			assertEquals(0, SolarTime.signed(bestTicks - SolarTime.NOON), 150, face.friendlyName() + " is brightest at " + bestTicks);
		}
	}

	@Test
	void timeRunsForwardEvenly() {
		double year = SolarTime.dayLength(UNIVERSE, CRADLE);
		double expected = SolarTime.DAY / year;

		for (CubeFace face : CubeFace.values()) {
			double before = dayTicks(CRADLE, face, 0);

			for (double t = 20; t < year; t += 20) {
				double now = dayTicks(CRADLE, face, t);
				double step = SolarTime.signed(now - before) / 20;
				assertEquals(expected, step, expected * 0.05, face.friendlyName() + " at " + t);
				before = now;
			}
		}
	}

	@Test
	void facesTakeTurnsRoundTheYear() {
		double year = SolarTime.dayLength(UNIVERSE, CRADLE);
		List<Double> noons = new ArrayList<>();

		for (CubeFace face : CubeFace.values()) {
			Vector3d p = ground(CRADLE, face);
			noons.add(SolarTime.ticksUntil(UNIVERSE, CRADLE, face, p.x, p.y, p.z, 0, SolarTime.NOON));
		}

		noons.sort(Double::compare);

		for (int i = 0; i < noons.size(); i++) {
			double gap = (i + 1 < noons.size() ? noons.get(i + 1) : noons.getFirst() + year) - noons.get(i);
			assertEquals(year / 6, gap, year * 0.02, "gap between noons " + noons);
		}
	}

	@Test
	void waitingLandsOnTheMomentAskedFor() {
		double year = SolarTime.dayLength(UNIVERSE, PEBBLE);

		for (BodySpec body : List.of(CRADLE, PEBBLE)) {
			for (CubeFace face : CubeFace.values()) {
				Vector3d p = ground(body, face);

				for (double t = 13; t < 3 * year; t += year / 7) {
					for (int target : new int[] {SolarTime.SUNRISE, SolarTime.NOON, SolarTime.SUNSET, SolarTime.MIDNIGHT}) {
						double wait = SolarTime.ticksUntil(UNIVERSE, body, face, p.x, p.y, p.z, t, target);
						// A moon's day runs a little unevenly as it circles its planet, so the next time can be slightly over a year away.
						assertTrue(wait >= 0 && wait < year * 1.05, "wait " + wait);
						double arrived = SolarTime.dayTicks(UNIVERSE, body, face, p.x, p.y, p.z, t + wait);
						assertEquals(0, SolarTime.signed(arrived - target), 2, body.name() + " " + face.friendlyName() + " aiming for " + target);
					}
				}
			}
		}
	}

	@Test
	void theMoonsDayIsItsPlanetsYear() {
		assertEquals(SolarTime.dayLength(UNIVERSE, CRADLE), SolarTime.dayLength(UNIVERSE, PEBBLE), 1e-9);
		assertEquals(GravityFieldYear.HOME, SolarTime.dayLength(UNIVERSE, CRADLE), 1);
	}

	@Test
	void spaceIsAlwaysNoon() {
		assertEquals(SolarTime.NOON, SolarTime.dayTicks(UNIVERSE, CRADLE, null, 0, 1000, 0, 12345), 1e-9);
		// Far above a face, in the thin outer air, the time leans towards noon.
		CubeFace face = CubeFace.POS_Y;
		Vector3d sun = SolarTime.sunDirection(UNIVERSE, CRADLE, 0, new Vector3d());
		Vector3d high = SolarTime.up(CRADLE, face, 0, CRADLE.ceilingRadius(), 0, sun, new Vector3d());
		assertEquals(0, high.distance(sun), 1e-9);
	}

	@Test
	void clockReading() {
		assertEquals("06:00", SolarTime.clock(SolarTime.SUNRISE));
		assertEquals("12:00", SolarTime.clock(SolarTime.NOON));
		assertEquals("18:00", SolarTime.clock(SolarTime.SUNSET));
		assertEquals("00:00", SolarTime.clock(SolarTime.MIDNIGHT));
		assertEquals("05:30", SolarTime.clock(23500));
	}

	/** The home planet's year, as set in the physics. */
	private static final class GravityFieldYear {
		static final double HOME = dev.outercraft.physics.GravityField.HOME_YEAR_TICKS;
	}
}
