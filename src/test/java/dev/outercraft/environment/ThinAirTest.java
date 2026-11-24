package dev.outercraft.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Thin air: a player's air runs down by how hard they work, reckoned the way hunger is. */
class ThinAirTest {
	@Test
	void restingIsEightTimesSlowerThanUnderWater() {
		int breaths = 0;

		for (int tick = 0; tick < 800; tick++) {
			breaths += ThinAir.resting(tick) ? 1 : 0;
		}

		assertEquals(100, breaths);
		assertEquals(1.0 / 8, ThinAir.perTick(0, false), 1e-12);
	}

	@Test
	void walkingIsFiveTimesSlowerAndSprintingFour() {
		assertEquals(1.0 / 5, ThinAir.perTick(ThinAir.WALK_SPEED, false), 1e-9);
		assertEquals(1.0 / 4, ThinAir.perTick(ThinAir.SPRINT_SPEED, true), 1e-9);
		// Sprinting costs more a block, not only a tick; crouching costs what walking does a block, at a third of the pace.
		assertTrue(ThinAir.SPRINTING > ThinAir.WALKING);
		double crouching = ThinAir.perTick(0.3 * ThinAir.WALK_SPEED, false);
		assertTrue(crouching > 1.0 / 8 && crouching < 1.0 / 6, "crouching " + crouching);
	}

	@Test
	void jumpingAndTheRestCostAsHungerDoes() {
		// The game's exhaustion: a jump 0.05, a sprinting jump 0.2, a blow 0.1, a block mined 0.005.
		assertEquals(1.1, 0.05 * ThinAir.PER_EXHAUSTION, 1e-9);
		assertEquals(4.4, 0.2 * ThinAir.PER_EXHAUSTION, 1e-9);
		assertEquals(2.2, 0.1 * ThinAir.PER_EXHAUSTION, 1e-9);
		assertEquals(0.11, 0.005 * ThinAir.PER_EXHAUSTION, 1e-9);

		// Sprint-jumping on Cradle's gravity, a jump every 12 ticks (one of them on the ground), comes to
		// about twice as slow as under water.
		int cycle = 12;
		double perCycle = cycle / (double) ThinAir.RESTING + 0.2 * ThinAir.PER_EXHAUSTION + ThinAir.SPRINT_SPEED * ThinAir.SPRINTING;
		assertEquals(0.5, perCycle / cycle, 0.03);
	}
}
