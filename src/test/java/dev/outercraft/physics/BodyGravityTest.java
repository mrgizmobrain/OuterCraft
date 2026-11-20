package dev.outercraft.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.StarHeat;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;

class BodyGravityTest {
	private static final Universe UNIVERSE = Universe.forSeed(20261117L);

	@Test
	void homeIsNormalMoonsAreLightBigPlanetsHeavy() {
		assertEquals(1.0, BodyGravity.factor(UNIVERSE.home()), 1e-12);
		assertEquals(0.5, BodyGravity.factor(UNIVERSE.body(SystemGenerator.HOME_MOON)), 1e-12);

		for (long seed = 0; seed < 20; seed++) {
			for (BodySpec body : Universe.forSeed(seed).bodies()) {
				double factor = BodyGravity.factor(body);
				assertTrue(factor >= 0.35 && factor <= 1.5, body.name() + " " + factor);

				if (body.kind() == BodySpec.Kind.MOON) {
					assertTrue(factor < 1, "moons are light: " + body.name());
				}
			}
		}
	}

	@Test
	void onlyPlanetsHaveAir() {
		assertTrue(LocalAir.hasAir(UNIVERSE.home()));
		assertFalse(LocalAir.hasAir(UNIVERSE.body(SystemGenerator.HOME_MOON)));
		assertFalse(LocalAir.hasAir(UNIVERSE.star()));
	}

	@Test
	void theStarsHeatRisesTowardIt() {
		BodySpec star = UNIVERSE.star();
		assertEquals(0, StarHeat.heat(star, star.scorchRadius()), 1e-12);
		assertEquals(1, StarHeat.heat(star, star.halfWidth()), 1e-12);
		assertEquals(1.5, StarHeat.heat(star, 0), 1e-12);
		assertTrue(StarHeat.heat(star, star.scorchRadius() + 100) < 0);
		// The old "burned up" distance is far past what an unprotected creature can bear.
		assertTrue(StarHeat.heat(star, star.burnRadius()) > 0.5);
	}
}
