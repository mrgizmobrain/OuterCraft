package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.junit.jupiter.api.Test;

class SystemGeneratorTest {
	private static final long[] SEEDS = new long[200];

	static {
		for (int i = 0; i < SEEDS.length; i++) {
			SEEDS[i] = i * 7919L - 1000;
		}
	}

	@Test
	void everyWorldStartsWithTheSameHomePlanetMoonAndStar() {
		for (long seed : SEEDS) {
			Universe u = Universe.forSeed(seed);
			assertEquals("Cradle", u.home().name());
			assertEquals(128, u.home().halfWidth());
			assertEquals("Pebble", u.body(1).name());
			assertEquals(BodySpec.Kind.MOON, u.body(1).kind());
			assertEquals(0, u.body(1).orbit().parent());
			assertEquals(BodySpec.Kind.STAR, u.star().kind());
			assertNull(u.parent(u.star()));
			assertEquals(u.star(), u.parent(u.home()));
		}
	}

	@Test
	void theSameSeedAlwaysGivesTheSameSystem() {
		assertEquals(SystemGenerator.generate(12345), SystemGenerator.generate(12345));
	}

	@Test
	void systemsHaveSeveralPlanetsWithUniqueNames() {
		int moons = 0;

		for (long seed : SEEDS) {
			List<BodySpec> bodies = Universe.forSeed(seed).bodies();
			long planets = bodies.stream().filter(b -> b.kind() == BodySpec.Kind.PLANET).count();
			// Cradle and four to seven more.
			assertTrue(planets >= 1 + SystemGenerator.MIN_PLANETS && planets <= 1 + SystemGenerator.MAX_PLANETS, seed + " has " + planets + " planets");
			Set<String> names = new HashSet<>();
			bodies.forEach(b -> assertTrue(names.add(b.name().toLowerCase(Locale.ROOT)), "two bodies called " + b.name()));
			moons += (int) bodies.stream().filter(b -> b.kind() == BodySpec.Kind.MOON).count();
		}

		assertTrue(moons > SEEDS.length * 1.3, "only " + moons + " moons in " + SEEDS.length + " systems");
	}

	@Test
	void noBodyGetsInAnotherOnesWay() {
		for (long seed : SEEDS) {
			List<BodySpec> bodies = Universe.forSeed(seed).bodies();

			// Every body after the star must fit among the ones before it, by the generator's own rules.
			for (int i = SystemGenerator.STAR + 1; i < bodies.size(); i++) {
				assertTrue(SystemGenerator.fits(bodies.subList(0, i), bodies.get(i)), "seed " + seed + ": " + bodies.get(i).name() + " does not fit");
			}
		}

		// Checked by hand for the fixed home moon: its whole reach stays clear of Cradle's ceiling and inside Cradle's reach.
		Universe u = Universe.forSeed(0);
		BodySpec cradle = u.home(), pebble = u.body(1);
		assertTrue(pebble.orbit().periapsis() - Universe.influenceRadius(pebble) > cradle.ceilingRadius() + SystemGenerator.CLEARANCE);
		assertTrue(pebble.orbit().apoapsis() + Universe.influenceRadius(pebble) < Universe.influenceRadius(cradle) - SystemGenerator.CLEARANCE);
	}

	@Test
	void theBeltChangesNothingElse() {
		for (long seed : new long[] {0, 1, 12345, -987654321}) {
			assertEquals(SystemGenerator.generate(seed, 1.5), SystemGenerator.system(seed, 1.5).bodies());
		}
	}

	@Test
	void everyWorldHasABeltClearOfThePlanets() {
		for (double scale : WorldScale.STEPS) {
			for (int s = 0; s < 40; s++) {
				long seed = SEEDS[s];
				Universe u = Universe.forSeed(seed, scale);
				assertEquals(1, u.belts().size(), seed + " at " + scale + "x");
				Belt belt = u.belts().get(0);
				List<OrbitingPlot> clusters = u.plotsAround(u.star());
				int count = clusters.size();
				assertTrue(count >= SystemGenerator.FEWEST_CLUSTERS && count <= SystemGenerator.MOST_CLUSTERS, count + " clusters at " + scale + "x");
				assertTrue(belt.lanes() >= 1 && belt.lanes() <= SystemGenerator.MOST_LANES);
				Set<String> names = new HashSet<>();
				u.bodies().forEach(b -> names.add(b.name().toLowerCase(Locale.ROOT)));
				assertTrue(names.add(belt.name().toLowerCase(Locale.ROOT)), "the belt's name is its own: " + belt.name());

				for (OrbitingPlot plot : clusters) {
					assertEquals(SystemGenerator.STAR, plot.parent());
					assertTrue(names.add(plot.name().toLowerCase(Locale.ROOT)));
					double r = plot.orbit().semiMajorAxis(), clearance = SystemGenerator.CLEARANCE * scale;
					assertTrue(r + plot.reach() < PlotLayout.Geometry.of(scale).spaceRadius(), "inside the star's space plot");
					assertTrue(r - plot.reach() > 3 * u.star().scorchRadius(), "clear of the star's heat");

					// Clear of every planet's region at every point of its orbit.
					for (BodySpec body : u.bodies()) {
						if (body.orbit() != null && body.orbit().parent() == SystemGenerator.STAR) {
							double influence = Universe.influenceRadius(body);
							boolean inside = r + plot.reach() + clearance <= body.orbit().periapsis() - influence + 1e-6;
							boolean outside = r - plot.reach() - clearance >= body.orbit().apoapsis() + influence - 1e-6;
							assertTrue(inside || outside, plot.name() + " runs into " + body.name() + " at " + scale + "x, seed " + seed);
						}
					}
				}
			}
		}
	}

	@Test
	void clustersNeverComeNearEachOther() {
		for (double scale : new double[] {0.25, 1, 1.5, 10}) {
			for (int s = 0; s < 20; s++) {
				Universe u = Universe.forSeed(SEEDS[s], scale);
				List<OrbitingPlot> plots = u.plots();
				double period = plots.get(0).orbit().period(u.star().mu());
				org.joml.Vector3d a = new org.joml.Vector3d(), b = new org.joml.Vector3d();

				for (double t = 0; t < period; t += period / 64) {
					for (int i = 0; i < plots.size(); i++) {
						for (int j = i + 1; j < plots.size(); j++) {
							u.stateOf(plots.get(i), t, a, null);
							u.stateOf(plots.get(j), t, b, null);
							double apart = a.distance(b), least = plots.get(i).reach() + plots.get(j).reach();
							assertTrue(apart > least, plots.get(i).name() + " and " + plots.get(j).name() + " only " + apart + " apart at " + scale + "x");
						}
					}
				}
			}
		}
	}

	@Test
	void everythingFitsInTheSpacePlots() {
		for (long seed : SEEDS) {
			Universe u = Universe.forSeed(seed);
			assertTrue(u.bodies().size() < 64, "the space plots of one row hold 64 bodies");

			for (BodySpec body : u.bodies()) {
				if (body.isStar()) {
					continue;
				}

				assertTrue(Universe.influenceRadius(body) < PlotLayout.Geometry.of(1).spaceRadius());

				if (u.parent(body).isStar()) {
					assertTrue(body.orbit().apoapsis() + Universe.influenceRadius(body) < PlotLayout.Geometry.of(1).spaceRadius(), body.name() + " goes outside the star's space plot");
				}
			}
		}
	}

	/**
	 * Satellites and space stations round the planets: Cradle always has a station and two satellites at
	 * least; every one goes round a planet, its reach clear of the planet's sky and its moons' regions and
	 * of every other one round it, and inside the planet's region.
	 */
	@Test
	void planetsHaveStationsAndSatellitesClearOfEverything() {
		for (long seed : SEEDS) {
			Universe u = Universe.forSeed(seed, 1.5);
			List<OrbitingPlot> round = u.plotsAround(u.home());
			assertEquals(1, round.stream().filter(p -> p.kind() == OrbitingPlot.Kind.STATION).count(), "Cradle's station, seed " + seed);
			assertTrue(round.stream().filter(p -> p.kind() == OrbitingPlot.Kind.SATELLITE).count() >= 2, "Cradle's satellites, seed " + seed);

			for (BodySpec planet : u.bodies()) {
				List<OrbitingPlot> plots = u.plotsAround(planet).stream().filter(p -> p.kind() != OrbitingPlot.Kind.ASTEROIDS).toList();

				for (OrbitingPlot plot : plots) {
					assertEquals(BodySpec.Kind.PLANET, planet.kind(), plot.name() + " goes round a planet");
					double r = plot.orbit().semiMajorAxis();
					assertTrue(r - plot.reach() > planet.ceilingRadius(), plot.name() + " clear of " + planet.name() + "'s sky, seed " + seed);
					assertTrue(r + plot.reach() < Universe.influenceRadius(planet), plot.name() + " inside " + planet.name() + "'s region, seed " + seed);

					for (BodySpec moon : u.children(planet)) {
						double influence = Universe.influenceRadius(moon);
						assertTrue(r + plot.reach() < moon.orbit().periapsis() - influence || r - plot.reach() > moon.orbit().apoapsis() + influence,
								plot.name() + " clear of " + moon.name() + ", seed " + seed);
					}

					for (OrbitingPlot other : plots) {
						if (other != plot) {
							assertTrue(Math.abs(r - other.orbit().semiMajorAxis()) > plot.reach() + other.reach(), plot.name() + " clear of " + other.name() + ", seed " + seed);
						}
					}
				}
			}
		}
	}

	/**
	 * The newer rules (2026-12-03): at small orbit sizes about as many planets and moons as at 1x, where the
	 * original rules lost about a planet and a moon and a half; everything still clear of everything else; and
	 * at 1x and up Cradle's region as the original rules have it.
	 */
	@Test
	void newerRulesKeepPlanetsAndMoonsAtSmallOrbitSizes() {
		int seeds = 120;
		double[] original = counts(seeds, 0.5, SystemGenerator.RULES_ORIGINAL), newer = counts(seeds, 0.5, SystemGenerator.RULES_SHRINK);
		double[] usual = counts(seeds, 1, SystemGenerator.RULES_ORIGINAL);
		System.out.printf("At 0.5x orbits, planets and moons a system: original rules %.2f and %.2f, newer %.2f and %.2f; at 1x original %.2f and %.2f%n",
				original[0], original[1], newer[0], newer[1], usual[0], usual[1]);
		assertTrue(newer[0] > original[0] + 0.8 && newer[1] > original[1] + 1, "the newer rules should keep more planets and moons at 0.5x");
		assertTrue(newer[0] > usual[0] - 0.3 && newer[1] > usual[1] - 0.3, "at 0.5x about as many as the original rules at 1x");

		for (double orbits : new double[] {0.5, 0.75, 1, 1.5}) {
			for (long seed = 0; seed < 40; seed++) {
				List<BodySpec> bodies = SystemGenerator.generate(seed * 31 + 5, 1.5, orbits, SystemGenerator.RULES_SHRINK);

				for (int i = SystemGenerator.STAR + 1; i < bodies.size(); i++) {
					assertTrue(SystemGenerator.fits(bodies.subList(0, i), bodies.get(i)), "seed " + seed + " at " + orbits + "x: " + bodies.get(i).name() + " does not fit");
				}

				if (orbits >= 1) {
					assertTrue(bodies.get(SystemGenerator.HOME).influence() == SystemGenerator.generate(seed * 31 + 5, 1.5, orbits, SystemGenerator.RULES_ORIGINAL)
							.get(SystemGenerator.HOME).influence(), "at 1x and up Cradle's region should be as it was");
				}
			}
		}

		assertTrue(SystemGenerator.generate(77, 1.5, 0.5, SystemGenerator.RULES_SHRINK).equals(SystemGenerator.generate(77, 1.5, 0.5, SystemGenerator.RULES_SHRINK)),
				"the newer rules should give the same system every time");
	}

	/** Planets besides Cradle, and moons, on average over some seeds of a 1.5x world. */
	private static double[] counts(int seeds, double orbits, int rules) {
		double planets = 0, moons = 0;

		for (long seed = 0; seed < seeds; seed++) {
			for (BodySpec body : SystemGenerator.generate(seed * 7919 + 3, 1.5, orbits, rules)) {
				planets += body.kind() == BodySpec.Kind.PLANET && body.index() != SystemGenerator.HOME ? 1 : 0;
				moons += body.kind() == BodySpec.Kind.MOON ? 1 : 0;
			}
		}

		return new double[] {planets / seeds, moons / seeds};
	}
}
