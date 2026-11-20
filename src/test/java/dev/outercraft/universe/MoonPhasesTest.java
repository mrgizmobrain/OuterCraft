package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.physics.GravityField;

class MoonPhasesTest {
	private static final Universe UNIVERSE = Universe.forSeed(20261117L);
	private static final BodySpec CRADLE = UNIVERSE.home();
	private static final BodySpec PEBBLE = UNIVERSE.body(SystemGenerator.HOME_MOON);

	@Test
	void companions() {
		assertEquals(PEBBLE, MoonPhases.companion(UNIVERSE, CRADLE));
		assertEquals(CRADLE, MoonPhases.companion(UNIVERSE, PEBBLE));
		assertNull(MoonPhases.companion(UNIVERSE, UNIVERSE.star()));
		assertEquals(-1, MoonPhases.phase(UNIVERSE, UNIVERSE.star(), 0));
	}

	@Test
	void oppositeTheStarIsFullAndBesideItIsNew() {
		Vector3d sun = new Vector3d(1, -1, 0).normalize(); // in the system's plane: square to (1, 1, 1)
		assertEquals(MoonPhases.FULL, MoonPhases.phase(MoonPhases.cycle(sun, new Vector3d(sun).negate().mul(1250))));
		assertEquals(MoonPhases.NEW, MoonPhases.phase(MoonPhases.cycle(sun, new Vector3d(sun).mul(1250))));
	}

	@Test
	void pebbleGoesThroughEveryPhaseInOrder() {
		// Pebble's lap round Cradle, slightly lengthened by Cradle's own motion round the star (one cycle of phases).
		double lap = PEBBLE.orbit().period(GravityField.mu(CRADLE));
		double year = CRADLE.orbit().period(GravityField.mu(UNIVERSE.star()));
		double cycle = 1 / (1 / lap - 1 / year);
		List<Integer> seen = new ArrayList<>();

		for (double t = 0; t < cycle; t += cycle / 400) {
			int phase = MoonPhases.phase(UNIVERSE, CRADLE, t);

			if (seen.isEmpty() || seen.getLast() != phase) {
				seen.add(phase);
			}
		}

		// Starting anywhere, the phases come in the game's order (0 full, 1, 2, ... 7, then 0 again).
		for (int i = 1; i < seen.size(); i++) {
			assertEquals((seen.get(i - 1) + 1) % MoonPhases.COUNT, seen.get(i), "phases out of order: " + seen);
		}

		assertTrue(seen.size() >= MoonPhases.COUNT, "every phase should come round in one cycle: " + seen);
	}

	@Test
	void fromTheMoonThePlanetShowsTheOppositePhase() {
		for (double t = 0; t < 20000; t += 1111) {
			double fromCradle = MoonPhases.cycle(UNIVERSE, CRADLE, t), fromPebble = MoonPhases.cycle(UNIVERSE, PEBBLE, t);
			double apart = Math.abs(fromCradle - fromPebble);
			// Half a cycle apart, give or take the small difference in where the star is seen from.
			assertEquals(0.5, Math.min(apart, 1 - apart), 0.05, "at " + t);
		}
	}
}
