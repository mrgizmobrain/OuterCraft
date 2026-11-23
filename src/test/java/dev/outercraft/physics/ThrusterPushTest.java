package dev.outercraft.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.item.FuelTank;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

class ThrusterPushTest {
	private static final BodySpec HOME = Universe.layout().home();
	private static final BodySpec MOON = Universe.layout().body(1);
	/** Speed a jump starts with, blocks per tick. */
	private static final double JUMP = 0.42;

	/**
	 * Jumps straight up from {@code start} blocks from the body's center (over the middle of a face) and
	 * holds a thruster pointing up for a whole tank, moving the way {@link SpacePhysics} moves a player:
	 * the game's own gravity and air drag, blended toward orbital motion with height. Returns the
	 * highest point reached, or the ceiling if it got out into space.
	 */
	private static double climb(BodySpec body, int tier, double start) {
		double gravity = 0.08 * BodyGravity.factor(body), push = ThrusterPush.perTick(tier);
		double r = start, v = JUMP * BodyGravity.jumpBoost(BodyGravity.factor(body)), highest = r;

		for (int tick = 0; tick < FuelTank.thrusterCapacity(tier) && r >= start; tick++) {
			double blend = GravityField.blend(body, 0, r, 0), orbital = -GravityField.mu(body) / (r * r);
			v += push;
			r += v;
			v = (1 - blend) * (v - gravity) * 0.98 + blend * (v + orbital);
			highest = Math.max(highest, r);

			if (r >= body.ceilingRadius()) {
				return body.ceilingRadius();
			}
		}

		return highest;
	}

	private static boolean escapes(BodySpec body, int tier, double start) {
		return climb(body, tier, start) >= body.ceilingRadius();
	}

	/** The lowest height (distance from the center) from which a thruster climbs into space, to the block. */
	private static double lowestEscape(BodySpec body, int tier) {
		for (double r = body.halfWidth(); r <= body.ceilingRadius(); r++) {
			if (escapes(body, tier, r)) {
				return r;
			}
		}

		return Double.POSITIVE_INFINITY;
	}

	@Test
	void tierThreeCannotLeaveTheHomePlanetFromTheGround() {
		// From the top of its highest hill: a big leap and a slow way back down, but no further.
		double hill = HOME.halfWidth() + HOME.terrainAmplitude() + 1;
		double highest = climb(HOME, 3, hill);
		assertTrue(highest - hill > 8 && highest - hill < 20, "tier III from a hilltop rose " + (highest - hill) + " blocks");

		// The same holds on every planet at least as big as home.
		for (BodySpec body : Universe.layout().bodies()) {
			if (body.hasSurface() && BodyGravity.factor(body) >= 1) {
				assertTrue(!escapes(body, 3, body.halfWidth() + body.terrainAmplitude() + 1), body.name() + " can be left from the ground");
			}
		}
	}

	@Test
	void tierThreeClimbsIntoSpaceOnlyFromNearTheBuildLimit() {
		// (About 32 blocks under it, where a leap carries you up into the fade.)
		assertTrue(escapes(HOME, 3, HOME.buildRadius() - 1), "tier III should climb into space from the top of the build height");
		double lowest = lowestEscape(HOME, 3);
		assertTrue(lowest > HOME.buildRadius() - 40, "tier III climbs into space from " + (HOME.buildRadius() - lowest) + " blocks under the build limit");
	}

	@Test
	void tierTwoClimbsFromTheBuildLimitAndTierOneDoesNot() {
		assertTrue(escapes(HOME, 2, HOME.buildRadius() - 1), "tier II should climb into space from the top of the build height");
		assertTrue(lowestEscape(HOME, 2) > lowestEscape(HOME, 3));
		assertTrue(!escapes(HOME, 1, HOME.buildRadius() - 1), "tier I is not meant for climbing against gravity");
	}

	@Test
	void tierOneGetsYouToWalkingSpeedInAboutASecondWhereThereIsNoWeight() {
		// Walking is about 4.3 blocks a second.
		double afterASecond = 20 * ThrusterPush.perTick(1);
		assertTrue(afterASecond > 0.15 && afterASecond < 0.3, "a second of tier I gives " + afterASecond * 20 + " blocks a second");
	}

	@Test
	void tiersGetStrongerAndTierThreeStaysUnderHomeGravity() {
		assertTrue(ThrusterPush.perTick(1) < ThrusterPush.perTick(2) && ThrusterPush.perTick(2) < ThrusterPush.perTick(3) && ThrusterPush.perTick(3) < ThrusterPush.perTick(4));
		assertTrue(ThrusterPush.perTick(3) < 0.08 * BodyGravity.factor(HOME));
		assertEquals(ThrusterPush.perTick(1), ThrusterPush.perTick(0));
		assertEquals(ThrusterPush.perTick(4), ThrusterPush.perTick(5));
	}

	@Test
	void tierFourLeavesEveryWorldFromTheGround() {
		for (BodySpec body : Universe.layout().bodies()) {
			if (body.hasSurface()) {
				assertTrue(escapes(body, 4, body.halfWidth() + 1), body.name() + " cannot be left from the ground with tier IV");
				assertTrue(ThrusterPush.perTick(4) > 1.5 * 0.08 * BodyGravity.factor(body), "tier IV should push well past " + body.name() + "'s pull");
			}
		}
	}

	@Test
	void theMoonCanBeLeftFromTheGround() {
		double ground = MOON.halfWidth() + 1;
		assertTrue(escapes(MOON, 3, ground), "tier III should lift off the moon");
		assertTrue(escapes(MOON, 2, ground), "tier II should lift off the moon");
	}
}
