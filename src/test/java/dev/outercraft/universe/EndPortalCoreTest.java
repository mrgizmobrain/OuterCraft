package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EndPortalCoreTest {
	@Test
	void aFewEyesAlreadyIn() {
		for (long seed = 1; seed < 40; seed++) {
			BodySpec moon = new BodySpec(SystemGenerator.HOME_MOON, "Moon", 48, seed, 0);
			int eyes = 0;

			for (int x = -2; x <= 2; x++) {
				for (int z = -2; z <= 2; z++) {
					boolean ring = Math.abs(x) == 2 && Math.abs(z) <= 1 || Math.abs(z) == 2 && Math.abs(x) <= 1;

					if (ring && EndPortalCore.hasEye(moon, x, z)) {
						eyes++;
					}
				}
			}

			assertEquals(EndPortalCore.EYES_IN, eyes, "seed " + seed);
		}
	}

	@Test
	void onlyInTheHomeMoon() {
		assertTrue(EndPortalCore.holdsIt(new BodySpec(SystemGenerator.HOME_MOON, "Moon", 48, 1L, 0)));
		assertFalse(EndPortalCore.holdsIt(new BodySpec(SystemGenerator.HOME, "Home", 192, 1L, 0)));
	}

	@Test
	void floatingInTheMiddleOfTheCore() {
		BodySpec moon = new BodySpec(SystemGenerator.HOME_MOON, "Moon", 96, 1L, 0);
		int core = moon.coreHalfWidth();
		// Inside the chamber, and its ring of 5 by 5 within the top face's own share of it there.
		assertTrue(EndPortalCore.height(moon) < core);
		assertTrue(EndPortalCore.height(moon) + 0.5 >= 2.5);
	}
}
