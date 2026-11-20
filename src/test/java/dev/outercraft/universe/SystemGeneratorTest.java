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
