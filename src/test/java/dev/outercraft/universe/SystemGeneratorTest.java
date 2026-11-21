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
				int count = u.plots().size();
				assertTrue(count >= SystemGenerator.FEWEST_CLUSTERS && count <= SystemGenerator.MOST_CLUSTERS, count + " clusters at " + scale + "x");
				assertTrue(belt.lanes() >= 1 && belt.lanes() <= SystemGenerator.MOST_LANES);
				Set<String> names = new HashSet<>();
				u.bodies().forEach(b -> names.add(b.name().toLowerCase(Locale.ROOT)));
				assertTrue(names.add(belt.name().toLowerCase(Locale.ROOT)), "the belt's name is its own: " + belt.name());

				for (OrbitingPlot plot : u.plots()) {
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

				assertTrue(Universe.influenceRadius(body) < PlotLayout.spaceRadius());

				if (u.parent(body).isStar()) {
					assertTrue(body.orbit().apoapsis() + Universe.influenceRadius(body) < PlotLayout.spaceRadius(), body.name() + " goes outside the star's space plot");
				}
			}
		}
	}
}
