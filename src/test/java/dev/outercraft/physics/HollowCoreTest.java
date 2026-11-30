package dev.outercraft.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.universe.BodySpec;

class HollowCoreTest {
	@Test
	void anEighthOfTheWidthAcrossAndAtLeastTwelve() {
		assertEquals(24, new BodySpec(0, "Big", 192, 1L, 0).coreHalfWidth());
		assertEquals(6, new BodySpec(0, "Small", 48, 1L, 0).coreHalfWidth());
		assertEquals(6, new BodySpec(0, "Tiny", 16, 1L, 0).coreHalfWidth());
	}

	@Test
	void gravityFadesToNothingInTheCore() {
		BodySpec body = new BodySpec(0, "Big", 192, 1L, 0);
		int core = body.coreHalfWidth();
		// Full down to twice the core's half-width, nothing in the core, halfway between.
		assertEquals(1, BodyGravity.coreFade(body, body.halfWidth()));
		assertEquals(1, BodyGravity.coreFade(body, 2 * core));
		assertEquals(0.5, BodyGravity.coreFade(body, 1.5 * core), 1e-9);
		assertEquals(0, BodyGravity.coreFade(body, core));
		assertEquals(0, BodyGravity.coreFade(body, 0));
		assertTrue(BodyGravity.coreFade(body, core + 1) > 0);
	}

	/** Weightless out to where a quarter of the pull is back, so no one hangs just outside the core with almost nothing pulling. */
	@Test
	void weightlessALittleRoundTheCore() {
		BodySpec body = new BodySpec(0, "Big", 192, 1L, 0);
		double top = BodyGravity.weightlessTop(body);
		assertEquals(30, top, 1e-9);
		assertEquals(BodyGravity.WEIGHTLESS_FADE, BodyGravity.coreFade(body, top), 1e-9);
	}
}
