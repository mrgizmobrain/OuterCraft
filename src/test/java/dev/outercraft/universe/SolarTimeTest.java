package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;

class SolarTimeTest {
	private static final Universe UNIVERSE = Universe.forSeed(20261117L);
	private static final BodySpec CRADLE = UNIVERSE.home();
	private static final BodySpec PEBBLE = UNIVERSE.body(SystemGenerator.HOME_MOON);

	/** How high the star stands over a face (sine of its elevation), as the body has turned by time t. */
	private static double elevation(Universe universe, BodySpec body, CubeFace face, double t) {
		Vector3d sun = SolarTime.sunInBody(universe, body, t, new Vector3d());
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

				double day = SolarTime.dayLength(universe, body);

				for (CubeFace face : CubeFace.values()) {
					double highest = -1, lowest = 1;
					int up = 0, samples = 720;

					for (int i = 0; i < samples; i++) {
						double e = elevation(universe, body, face, i * day / samples);
						highest = Math.max(highest, e);
						lowest = Math.min(lowest, e);
						up += e > 0 ? 1 : 0;
					}

					String where = "seed " + seed + ", " + body.name() + " " + face.friendlyName();
					// The star climbs to about 55 degrees (sine 0.82) and sinks as far below; never overhead, never only on the horizon.
					assertTrue(highest > 0.7 && highest < 0.9, where + ": highest " + highest);
					assertTrue(lowest < -0.7 && lowest > -0.9, where + ": lowest " + lowest);
					// Half the day, give or take: a moon is close enough to its planet, compared with the star, that the star seems to
					// speed up and slow down over its month, which lengthens day on some of its faces and night on others.
					assertEquals(0.5, up / (double) samples, body.kind() == BodySpec.Kind.MOON ? 0.15 : 0.06, where + ": share of the day with the star up");
				}
			}
		}
	}

	@Test
	void theClockSaysDayExactlyWhenTheStarIsUp() {
		for (BodySpec body : List.of(CRADLE, PEBBLE)) {
			double day = SolarTime.dayLength(UNIVERSE, body);

			for (CubeFace face : CubeFace.values()) {
				for (double t = 0; t < day; t += day / 250) {
					double ticks = dayTicks(body, face, t);
					double e = elevation(UNIVERSE, body, face, t);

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
		double day = SolarTime.dayLength(UNIVERSE, CRADLE);

		for (CubeFace face : CubeFace.values()) {
			double best = -2, bestTicks = -1;

			for (double t = 0; t < day; t += 10) {
				double e = elevation(UNIVERSE, CRADLE, face, t);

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
		double day = SolarTime.dayLength(UNIVERSE, CRADLE);
		double expected = SolarTime.DAY / day;

		for (CubeFace face : CubeFace.values()) {
			double before = dayTicks(CRADLE, face, 0);

			for (double t = 20; t < 3 * day; t += 20) {
				double now = dayTicks(CRADLE, face, t);
				double step = SolarTime.signed(now - before) / 20;
				assertEquals(expected, step, expected * 0.05, face.friendlyName() + " at " + t);
				before = now;
			}
		}
	}

	@Test
	void facesTakeTurnsRoundTheDay() {
		double day = SolarTime.dayLength(UNIVERSE, CRADLE);
		List<Double> noons = new ArrayList<>();

		for (CubeFace face : CubeFace.values()) {
			Vector3d p = ground(CRADLE, face);
			noons.add(SolarTime.ticksUntil(UNIVERSE, CRADLE, face, p.x, p.y, p.z, 0, SolarTime.NOON));
		}

		noons.sort(Double::compare);

		for (int i = 0; i < noons.size(); i++) {
			double gap = (i + 1 < noons.size() ? noons.get(i + 1) : noons.getFirst() + day) - noons.get(i);
			assertEquals(day / 6, gap, day * 0.02, "gap between noons " + noons);
		}
	}

	@Test
	void waitingLandsOnTheMomentAskedFor() {
		for (BodySpec body : List.of(CRADLE, PEBBLE)) {
			double day = SolarTime.dayLength(UNIVERSE, body);

			for (CubeFace face : CubeFace.values()) {
				Vector3d p = ground(body, face);

				for (double t = 13; t < 3 * day; t += day / 7) {
					for (int target : new int[] {SolarTime.SUNRISE, SolarTime.NOON, SolarTime.SUNSET, SolarTime.MIDNIGHT}) {
						double wait = SolarTime.ticksUntil(UNIVERSE, body, face, p.x, p.y, p.z, t, target);
						// The day runs very slightly unevenly (slightly oval orbits), so the next time can be a little over a day away.
						assertTrue(wait >= 0 && wait < day * 1.05, "wait " + wait);
						double arrived = SolarTime.dayTicks(UNIVERSE, body, face, p.x, p.y, p.z, t + wait);
						assertEquals(0, SolarTime.signed(arrived - target), 2, body.name() + " " + face.friendlyName() + " aiming for " + target);
					}
				}
			}
		}
	}

	@Test
	void cradlesDayIsTwentyMinutesAtEverySize() {
		for (double scale : WorldScale.STEPS) {
			Universe universe = Universe.forSeed(5, scale);
			BodySpec home = universe.home();
			assertEquals(SystemGenerator.HOME_DAY_TICKS, SolarTime.dayLength(universe, home), 1e-6, "at " + scale + "x");

			// Measured: from one noon to the next, on every face.
			for (CubeFace face : CubeFace.values()) {
				Vector3d p = ground(home, face);
				double noon = SolarTime.ticksUntil(universe, home, face, p.x, p.y, p.z, 0, SolarTime.NOON);
				double next = noon + 100 + SolarTime.ticksUntil(universe, home, face, p.x, p.y, p.z, noon + 100, SolarTime.NOON);
				// (A slightly oval orbit makes single days a few seconds longer or shorter.)
				assertEquals(SystemGenerator.HOME_DAY_TICKS, next - noon, 60, face.friendlyName() + " at " + scale + "x");
			}
		}
	}

	@Test
	void otherPlanetsHaveDaysOfTenToFortyMinutes() {
		int planets = 0;

		for (long seed = 0; seed < 100; seed++) {
			Universe universe = Universe.forSeed(seed);

			for (BodySpec body : universe.bodies()) {
				if (body.kind() == BodySpec.Kind.PLANET && body != universe.home()) {
					double day = SolarTime.dayLength(universe, body);
					assertTrue(day >= SystemGenerator.SHORTEST_DAY - 1e-6 && day <= SystemGenerator.LONGEST_DAY + 1e-6, body.name() + " has a day of " + day);
					planets++;
				}
			}
		}

		assertTrue(planets > 200, "only " + planets + " planets in 100 systems");
	}

	@Test
	void theMoonsDayIsItsMonthOfSeveralDays() {
		double lap = PEBBLE.orbit().period(GravityField.mu(CRADLE));
		double year = CRADLE.orbit().period(GravityField.mu(UNIVERSE.star()));
		double month = SolarTime.dayLength(UNIVERSE, PEBBLE);
		assertEquals(1 / (1 / lap - 1 / year), month, 1e-6 * month);
		double days = month / SolarTime.dayLength(UNIVERSE, CRADLE);
		assertTrue(days > 4 && days < 9, "Pebble's month is " + days + " of Cradle's days");
	}

	@Test
	void moonsKeepOneFaceTowardTheirPlanet() {
		for (long seed : new long[] {0, 3, 42, 20261117L}) {
			Universe universe = Universe.forSeed(seed);

			for (BodySpec moon : universe.bodies()) {
				if (moon.kind() != BodySpec.Kind.MOON) {
					continue;
				}

				BodySpec planet = universe.parent(moon);
				double lap = moon.orbit().period(GravityField.mu(planet));
				Vector3d first = null;

				for (double t = 0; t < 2 * lap; t += lap / 50) {
					Vector3d toPlanet = new Vector3d();
					universe.relativeState(planet, moon, t, toPlanet, null);
					moon.spin().toBody(toPlanet.normalize(), t, toPlanet);

					if (first == null) {
						first = toPlanet;
					}

					// A slightly oval, slightly tilted orbit makes the planet wobble a little in the sky; no more.
					double drift = Math.toDegrees(first.angle(toPlanet));
					assertTrue(drift < 12, moon.name() + " turned " + drift + " degrees away from " + planet.name());
				}
			}
		}

		// From Pebble's top face Cradle hangs high in the sky, about 55 degrees up.
		Vector3d toCradle = new Vector3d();

		for (double t = 0; t < 200000; t += 9999) {
			UNIVERSE.relativeState(CRADLE, PEBBLE, t, toCradle, null);
			PEBBLE.spin().toBody(toCradle.normalize(), t, toCradle);
			assertEquals(55, Math.toDegrees(Math.asin(toCradle.y)), 8, "Cradle's height over Pebble's top face");
		}
	}

	@Test
	void spaceIsAlwaysNoon() {
		assertEquals(SolarTime.NOON, SolarTime.dayTicks(UNIVERSE, CRADLE, null, 0, 1000, 0, 12345), 1e-9);
		// Far above a face, in the thin outer air, the time leans toward noon.
		CubeFace face = CubeFace.POS_Y;
		Vector3d sun = SolarTime.sunInBody(UNIVERSE, CRADLE, 0, new Vector3d());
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
}
