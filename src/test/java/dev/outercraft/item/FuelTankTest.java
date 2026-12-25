package dev.outercraft.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.physics.ThrusterPush;

/** How much fuel each tank holds, and what gunpowder adds (asked for on 2026-11-22). */
class FuelTankTest {
	private static final int MINUTE = 20 * 60, SECOND = 20;

	/** A Thruster holds a minute of fuel for each tier; a thruster pack five minutes; everything fits the saved component. */
	@Test
	void tanksHoldAMinuteATierAndThePackFive() {
		for (int tier = 1; tier <= ThrusterPush.MAX_TIER; tier++) {
			assertEquals(tier * MINUTE, FuelTank.thrusterCapacity(tier), "tier " + tier);
			assertTrue(FuelTank.thrusterCapacity(tier) <= FuelTank.MOST, "tier " + tier + " should fit the fuel component");
		}

		assertEquals(4 * MINUTE, FuelTank.thrusterCapacity(ThrusterPush.MAX_TIER + 1), "past the top tier, the top tier's");
		assertEquals(5 * MINUTE, ThrusterPackItem.CAPACITY, "the thruster pack");
		assertEquals(ThrusterPackItem.CAPACITY, FuelTank.MOST);
	}

	/** Each gunpowder adds 5 seconds whatever it goes into, so the eight a crafting grid has room for beside a tank add 40. */
	@Test
	void gunpowderAddsFiveSecondsEach() {
		assertEquals(5 * SECOND, FuelTank.PER_GUNPOWDER);
		assertEquals(40 * SECOND, 8 * FuelTank.PER_GUNPOWDER);
	}
}
