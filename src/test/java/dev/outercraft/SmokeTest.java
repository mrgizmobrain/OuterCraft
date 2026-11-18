package dev.outercraft;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Proves the unit-test pipeline runs. Real math tests arrive with the {@code math} package. */
class SmokeTest {
	@Test
	void modIdIsStable() {
		// Save files, packets and resource paths all embed this id, so it must never drift.
		assertEquals("outercraft", OuterCraft.MOD_ID);
	}
}
