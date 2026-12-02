package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import dev.outercraft.physics.BodyGravity;
import dev.outercraft.physics.GravityField;

class WorldScaleTest {
	private static final long[] SEEDS = new long[60];

	static {
		for (int i = 0; i < SEEDS.length; i++) {
			SEEDS[i] = i * 104729L - 7;
		}
	}

	@Test
	void everyWorldHeightIsAValidDimensionAndFitsTheBiggestPlanetItIsFor() {
		double previous = 0;

		for (WorldScale.Band band : WorldScale.BANDS) {
			assertTrue(band.upTo() > previous, "bands go from small to big");
			previous = band.upTo();
			assertEquals(0, band.minY() % 16, band.id());
			assertEquals(0, band.height() % 16, band.id());
			assertTrue(band.minY() >= -2032 && band.maxY() - 1 <= 2031, band.id() + " is taller than the game allows");
			assertTrue(WorldScale.fits(band, WorldScale.halfWidth(WorldScale.LARGEST_BASE_HALF_WIDTH, band.upTo())), band.id());
		}

		assertEquals(WorldScale.MAX, previous);
		assertEquals("universe", WorldScale.band(1).id(), "worlds of the original size keep their dimension type");
	}

	@Test
	void everyBodyOfEveryWorldFitsItsWorldsHeightAndSpace() {
		for (double scale : WorldScale.STEPS) {
			WorldScale.Band band = WorldScale.band(scale);
			PlotLayout.Geometry geometry = PlotLayout.Geometry.of(scale);

			for (long seed : SEEDS) {
				List<BodySpec> bodies = SystemGenerator.generate(seed, scale);

				for (BodySpec body : bodies) {
					assertEquals(scale, body.scale());

					if (body.hasSurface()) {
						assertTrue(WorldScale.fits(band, body.halfWidth()), body.name() + " does not fit a " + scale + "x world's height");
						assertTrue(2 * body.ceilingRadius() + 1024 <= geometry.plotSize(), body.name() + " does not fit its plots at " + scale + "x");
					}

					if (body.orbit() != null && bodies.get(body.orbit().parent()).isStar()) {
						assertTrue(body.orbit().apoapsis() + Universe.influenceRadius(body) < geometry.spaceRadius(), body.name() + " leaves the star's space at " + scale + "x");
					}
				}

				// The same rules as at 1x: nothing gets in anything else's way.
				for (int i = SystemGenerator.STAR + 1; i < bodies.size(); i++) {
					assertTrue(SystemGenerator.fits(bodies.subList(0, i), bodies.get(i)), "seed " + seed + " at " + scale + "x: " + bodies.get(i).name());
				}
			}
		}
	}

	@Test
	void everySizeHasTheHomeSystemWithPebbleClearOfCradlesSkyAndInsideItsRegion() {
		for (double scale : WorldScale.STEPS) {
			for (long seed : SEEDS) {
				Universe u = Universe.forSeed(seed, scale);
				BodySpec cradle = u.home(), pebble = u.body(SystemGenerator.HOME_MOON);
				assertEquals("Cradle", cradle.name());
				assertEquals("Pebble", pebble.name());
				assertEquals(WorldScale.halfWidth(128, scale), cradle.halfWidth());
				assertEquals(GravityField.HOME_ORBIT_RADIUS * scale, cradle.orbit().semiMajorAxis(), 1e-6);
				assertTrue(pebble.orbit().periapsis() - Universe.influenceRadius(pebble) > cradle.ceilingRadius() + SystemGenerator.CLEARANCE * scale, "at " + scale + "x");
				assertTrue(pebble.orbit().apoapsis() + Universe.influenceRadius(pebble) < Universe.influenceRadius(cradle) - SystemGenerator.CLEARANCE * scale,
						"at " + scale + "x");
				assertTrue(u.bodies().size() >= 4 || scale < 1, "at least one more planet from 1x up, seed " + seed + " at " + scale + "x");
			}
		}

		// At the sizes that keep their proportions, the same seed gives the same distances, only scaled.
		Universe original = Universe.forSeed(42, 1), big = Universe.forSeed(42, 4);
		assertEquals(original.body(1).orbit().semiMajorAxis() * 4, big.body(1).orbit().semiMajorAxis(), 1e-6);
	}

	@Test
	void gravityAndDaysStayTheSameWhileOrbitsSlowDownWithTheSquareRootOfSize() {
		Universe original = Universe.forSeed(0, 1);
		BodySpec home = original.home();
		double year = home.orbit().period(GravityField.mu(original.star()));

		for (double scale : WorldScale.STEPS) {
			Universe u = Universe.forSeed(0, scale);
			assertEquals(1, BodyGravity.factor(u.home()), 1e-9, "Cradle's gravity at " + scale + "x");
			assertEquals(WorldScale.speed(scale) * GravityField.lowOrbitSpeed(home), GravityField.lowOrbitSpeed(u.home()), 1e-9);
			assertEquals(year * WorldScale.speed(scale), u.home().orbit().period(GravityField.mu(u.star())), year * 1e-9, "the year at " + scale + "x");
		}
	}

	@Test
	void theSliderOffersOnlySizesThatWork() {
		assertEquals(WorldScale.MIN, WorldScale.STEPS.get(0));
		assertEquals(WorldScale.MAX, WorldScale.STEPS.get(WorldScale.STEPS.size() - 1));
		assertTrue(WorldScale.STEPS.contains(WorldScale.DEFAULT));
		assertTrue(WorldScale.STEPS.contains(1.0));
		assertEquals(1.5, WorldScale.nearestStep(1.4));
		assertEquals(192, WorldScale.halfWidth(128, 1.5));
		assertEquals(16, WorldScale.halfWidth(48, 0.25), "the smallest bodies stop at the smallest face there can be");
	}

	@Test
	void tallWorldsKeepAShorterServerView() {
		for (WorldScale.Band band : WorldScale.BANDS) {
			int cap = WorldScale.viewCap(band.height());

			if (band.height() <= WorldScale.TALL) {
				assertEquals(Integer.MAX_VALUE, cap, band.id() + " should not be capped");
			} else {
				assertTrue(cap >= 8 && cap < 16, band.id() + ": " + cap);
				// About as many sub-chunks as a 1024-block world at 16 chunks, or fewer.
				assertTrue(cap <= 8 || Math.pow(2 * cap + 1, 2) * band.height() <= Math.pow(33, 2) * WorldScale.TALL, band.id() + ": " + cap);
			}
		}

		assertEquals(8, WorldScale.viewCap(WorldScale.band(WorldScale.MAX).height()));
		assertEquals(13, WorldScale.viewCap(WorldScale.band(4).height()));
	}

	/**
	 * Orbits nearer or farther apart (asked for on 2026-12-01, so the star and moon look bigger in the sky):
	 * at every world size and orbit size, every body fits its space, nothing is in anything's way, every
	 * year is as long as with the usual orbits, Cradle is still temperate, and the star and Pebble are
	 * nearer in proportion.
	 */
	@Test
	void orbitsNearerOrFartherKeepYearsAndKindsAndFit() {
		for (double scale : new double[] {0.25, 1, 1.5, 4, 10}) {
			Universe usual = Universe.forSeed(SEEDS[3], scale);
			double year = usual.home().orbit().period(GravityField.mu(usual.star()));

			for (double orbits : WorldScale.ORBIT_STEPS) {
				PlotLayout.Geometry geometry = PlotLayout.Geometry.of(scale, orbits);
				assertTrue(geometry.spaceRadius() > SystemGenerator.reach(scale, orbits), "the star's space holds the system at " + scale + "x, orbits " + orbits);

				for (int i = 0; i < 12; i++) {
					long seed = SEEDS[i];
					Universe u = Universe.forSeed(seed, scale, orbits);
					List<BodySpec> bodies = u.bodies();
					assertEquals(orbits, u.orbits());
					assertEquals(year, u.home().orbit().period(GravityField.mu(u.star())), year * 1e-9, "Cradle's year at " + scale + "x, orbits " + orbits);
					assertEquals(PlanetType.TEMPERATE, u.type(u.home()), "Cradle at " + scale + "x, orbits " + orbits);
					assertEquals(GravityField.HOME_ORBIT_RADIUS * scale * orbits, u.home().orbit().semiMajorAxis(), 1e-6);

					for (BodySpec body : bodies) {
						if (body.orbit() != null && bodies.get(body.orbit().parent()).isStar()) {
							assertTrue(body.orbit().apoapsis() + Universe.influenceRadius(body) < geometry.spaceRadius(),
									body.name() + " leaves the star's space at " + scale + "x, orbits " + orbits);
						}
					}

					for (int b = SystemGenerator.STAR + 1; b < bodies.size(); b++) {
						assertTrue(SystemGenerator.fits(bodies.subList(0, b), bodies.get(b)), "seed " + seed + " at " + scale + "x, orbits " + orbits + ": " + bodies.get(b).name());
					}

					if (orbits < 1 && scale >= 1) {
						Universe same = Universe.forSeed(seed, scale);
						assertTrue(u.body(SystemGenerator.HOME_MOON).orbit().semiMajorAxis() < same.body(SystemGenerator.HOME_MOON).orbit().semiMajorAxis(),
								"Pebble nearer with nearer orbits at " + scale + "x, orbits " + orbits);
					}
				}

				// Its space plots inside the world, for every body there could be.
				try {
					PlotLayout.use(geometry);
					int last = 4 * SystemGenerator.MAX_PLANETS * 4;
					assertTrue(PlotLayout.spaceOriginX(last) + PlotLayout.spaceRadius() < 29_999_984, "space plots inside the world at " + scale + "x, orbits " + orbits);
				} finally {
					PlotLayout.use(PlotLayout.Geometry.of(1));
				}
			}
		}
	}
}
