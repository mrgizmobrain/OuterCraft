package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.Test;

import dev.outercraft.galaxy.Galaxy;

class GalacticCenterTest {
	private static final long[] SEEDS = {0, 1, 42};

	@Test
	void itIsAtTheWorldsMiddleWithNoSystemNearIt() {
		for (long seed : SEEDS) {
			Interstellar map = Interstellar.of(Galaxy.seedFor(seed), 1, 1);
			Vector3dc hole = map.blackHole();
			Vector3d home = map.place(0);
			System.out.printf("seed %d: black hole %,.0f blocks from home%n", seed, hole.distance(home));
			assertEquals(0, hole.length(), 1e-12);
			assertTrue(hole.distance(home) > 10_000_000, seed + ": well away from home");

			for (int i = 0; i < map.count(); i++) {
				assertTrue(map.place(i).distance(hole) >= Galaxy.HOLE_CLEARING + map.edge() - 1, seed + ": system " + i + " too near it");
			}
		}
	}

	@Test
	void itPullsAndSlowsTimeNearer() {
		assertEquals(0, GalacticCenter.pull(GalacticCenter.ZONE + 1));
		assertTrue(GalacticCenter.pull(GalacticCenter.HORIZON * 2) >= 1, "past a Thruster's push near it");
		assertTrue(GalacticCenter.pull(1_800_000) < 0.002, "gentle far off");
		assertTrue(GalacticCenter.pull(200_000) > 0.1, "well past a rocket's push 200,000 off");
		// Real gravity (2026-12-16): far out as it was, the inverse square; within its innermost stable orbit, stronger.
		assertEquals(4e9 / (500_000.0 * 500_000.0), GalacticCenter.pull(500_000), 0.03 * 4e9 / (500_000.0 * 500_000.0));
		assertTrue(GalacticCenter.pull(45_000) > 4e9 / (45_000.0 * 45_000.0) * 1.2, "stronger near it than the plain inverse square");
		assertTrue(GalacticCenter.timeRate(1_000_000) > 0.97 && GalacticCenter.timeRate(20_000) < 0.3);
		assertEquals(GalacticCenter.SLOWEST, GalacticCenter.timeRate(GalacticCenter.HORIZON), 1e-12);
	}
}
