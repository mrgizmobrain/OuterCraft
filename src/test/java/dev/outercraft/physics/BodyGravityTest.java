package dev.outercraft.physics;

import java.util.List;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.StarHeat;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.WorldScale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
	void aJumpClearsABlockEvenOnTheHeaviestPlanets() {
		for (double factor = 0.35; factor <= 1.5 + 1e-9; factor += 0.01) {
			assertTrue(jumpPeak(factor) >= 1.03, "at " + factor + "x a jump only reaches " + jumpPeak(factor));
		}

		for (double scale : WorldScale.STEPS) {
			for (long seed = 0; seed < 10; seed++) {
				for (BodySpec body : Universe.forSeed(seed, scale).bodies()) {
					if (body.hasSurface()) {
						assertTrue(jumpPeak(BodyGravity.factor(body)) >= 1.03, body.name() + " at " + scale + "x");
					}
				}
			}
		}

		// Legs are only stronger where they have to be.
		assertEquals(1, BodyGravity.jumpBoost(1.0), 1e-12);
		assertEquals(1, BodyGravity.jumpBoost(BodyGravity.JUMPS_A_BLOCK_UP_TO), 1e-12);
		assertTrue(jumpPeak(1.5) < 1.15, "no higher than needed: " + jumpPeak(1.5));
	}

	/** How high a jump lifts the feet, moving as the game moves a jumper: move, then gravity, then air drag. */
	private static double jumpPeak(double factor) {
		double y = 0, v = 0.42 * BodyGravity.jumpBoost(factor), highest = 0;

		while (v > 0) {
			y += v;
			highest = Math.max(highest, y);
			v = (v - 0.08 * factor) * 0.98;
		}

		return highest;
	}

	@Test
	void looseBitsFallWithTheGroundButFloatInSpace() {
		Universe universe = Universe.forSeed(20261120L, 1.5);

		for (BodySpec body : List.of(universe.home(), universe.body(SystemGenerator.HOME_MOON))) {
			Frame top = new Frame(body, CubeFace.POS_Y);
			Vector3d ground = top.transform().bodyToPlot(new Vector3d(3, body.halfWidth() + 2, -5), new Vector3d());
			assertEquals(BodyGravity.factor(body), BodyGravity.looseFactorIn(top, ground.x, ground.y, ground.z, 0), 1e-9, body.name() + " on the ground");
			Vector3d high = top.transform().bodyToPlot(new Vector3d(0, body.ceilingRadius() + 1, 0), new Vector3d());
			assertEquals(0, BodyGravity.looseFactorIn(top, high.x, high.y, high.z, 0), 1e-9, body.name() + " at the ceiling");
		}

		assertEquals(0, BodyGravity.looseFactorIn(universe.home().spaceFrame(), 0, 100, 0, 0), "in space");
		OrbitingPlot cluster = universe.plots().get(0);
		assertTrue(cluster.isWeightless());
		assertEquals(0, BodyGravity.looseFactorIn(Frame.of(universe.star(), cluster), 0, 0, 0, 0), "weightless");
		assertEquals(1, BodyGravity.looseFactorIn(null, 0, 0, 0, 0), "between maps");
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
