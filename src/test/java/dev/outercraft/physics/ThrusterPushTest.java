package dev.outercraft.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.item.FuelTank;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.WorldScale;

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
		return climb(body, tier, start, FuelTank.thrusterCapacity(tier));
	}

	private static double climb(BodySpec body, int tier, double start, int ticks) {
		double gravity = 0.08 * BodyGravity.factor(body), push = ThrusterPush.perTick(tier);
		double r = start, v = JUMP * BodyGravity.jumpBoost(BodyGravity.factor(body)), highest = r;

		for (int tick = 0; tick < ticks && r >= start; tick++) {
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

	/** How many ticks of burn it takes to climb into space from there; the whole tank if it does not get there. */
	private static int ticksToSpace(BodySpec body, int tier, double start) {
		int least = 0, most = FuelTank.thrusterCapacity(tier);

		while (least < most) {
			int middle = (least + most) / 2;

			if (climb(body, tier, start, middle) >= body.ceilingRadius()) {
				most = middle;
			} else {
				least = middle + 1;
			}
		}

		return least;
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

	/** Asked for on 2026-12-25: a tier III gets off home from the ground, and with most of its tank left. In worlds of every size. */
	@Test
	void tierThreeLeavesTheHomePlanetFromTheGround() {
		for (double scale : WorldScale.STEPS) {
			BodySpec home = Universe.forSeed(42, scale).home();
			double ground = home.halfWidth() + 1;
			int ticks = ticksToSpace(home, 3, ground);
			System.out.printf("At %.2fx, a tier III climbs from Cradle's ground (%.0f blocks from its middle) into space (%.0f) in %d ticks of its %d; a tier II from %.0f, the build limit being %.0f%n", scale, ground,
					(double) home.ceilingRadius(), ticks, FuelTank.thrusterCapacity(3), lowestEscape(home, 2), (double) home.buildRadius());
			assertTrue(ticks < 0.5 * FuelTank.thrusterCapacity(3), "at " + scale + "x it took " + ticks + " ticks of a tank of " + FuelTank.thrusterCapacity(3));
		}
	}

	/** The heaviest worlds (hothouses) are left with a tier IV only. */
	@Test
	void tierThreeIsHeldByTheHeaviestWorlds() {
		int held = 0;

		for (BodySpec body : Universe.layout().bodies()) {
			if (body.hasSurface()) {
				boolean heavy = 0.08 * BodyGravity.factor(body) > ThrusterPush.perTick(3);
				assertEquals(!heavy, escapes(body, 3, body.halfWidth() + body.terrainAmplitude() + 1), body.name() + ", which pulls " + BodyGravity.factor(body) + " times as hard as home");
				held += heavy ? 1 : 0;
			}
		}

		System.out.println("Worlds a tier III cannot leave from the ground: " + held);
	}

	@Test
	void tierTwoClimbsIntoSpaceOnlyFromNearTheBuildLimitAndTierOneNowhere() {
		// From the top of home's highest hill: a big leap and a slow way back down, but no further.
		double hill = HOME.halfWidth() + HOME.terrainAmplitude() + 1;
		double highest = climb(HOME, 2, hill);
		assertTrue(highest - hill > 4 && highest - hill < 20, "tier II from a hilltop rose " + (highest - hill) + " blocks");

		// (About 32 blocks under it, where a leap carries you up into the fade.)
		assertTrue(escapes(HOME, 2, HOME.buildRadius() - 1), "tier II should climb into space from the top of the build height");
		double lowest = lowestEscape(HOME, 2);
		assertTrue(lowest > HOME.buildRadius() - 40, "tier II climbs into space from " + (HOME.buildRadius() - lowest) + " blocks under the build limit");
		assertTrue(!escapes(HOME, 1, HOME.buildRadius() - 1), "tier I is not meant for climbing against gravity");
	}

	/**
	 * The way up the README tells of, before the Nether's blaze rods can be had: a tier II fired straight up from a tower over a corner of one of home's
	 * faces, where it pulls least, some 200 blocks high at the usual size. A tower in a face's middle has to be higher.
	 */
	@Test
	void tierTwoLeavesFromATowerOverACorner() {
		BodySpec home = Universe.forSeed(42, WorldScale.DEFAULT).home();
		int corner = lowestTower(home, 2, home.halfWidth() - 3), middle = lowestTower(home, 2, 0);
		System.out.printf("A tier II leaves Cradle from a tower of %d blocks over a corner, of %d in a face's middle%n", corner, middle);
		assertTrue(corner < 200 && corner > 100, "over a corner: " + corner);
		assertTrue(middle > corner + 40, "in the middle: " + middle);
	}

	/** How high over the ground a tower has to be for a thruster fired straight up from it to reach space, this far from the face's middle both ways. */
	private static int lowestTower(BodySpec body, int tier, double aside) {
		for (int tower = 0; ; tower++) {
			double x = aside, y = body.halfWidth() + 1 + tower, z = aside, vx = 0, vy = JUMP, vz = 0, gravity = 0.08 * BodyGravity.factor(body);

			for (int tick = 0; tick < FuelTank.thrusterCapacity(tier) && y >= body.halfWidth() + 1 + tower; tick++) {
				double blend = GravityField.blend(body, x, y, z), pull = GravityField.mu(body) / Math.pow(x * x + y * y + z * z, 1.5);
				vy += ThrusterPush.perTick(tier);
				x += vx;
				y += vy;
				z += vz;
				vx = (1 - blend) * vx * 0.91 + blend * (vx - pull * x);
				vy = (1 - blend) * (vy - gravity) * 0.98 + blend * (vy - pull * y);
				vz = (1 - blend) * vz * 0.91 + blend * (vz - pull * z);

				if (y >= body.ceilingRadius()) {
					return tower;
				}
			}
		}
	}

	@Test
	void tierOneGetsYouToWalkingSpeedInAboutASecondWhereThereIsNoWeight() {
		// Walking is about 4.3 blocks a second, sprinting 5.6.
		double afterASecond = 20 * ThrusterPush.perTick(1);
		assertTrue(afterASecond > 0.2 && afterASecond < 0.3, "a second of tier I gives " + afterASecond * 20 + " blocks a second");
	}

	@Test
	void tiersGetStrongerAndHomePullsHarderThanTierTwoButNotTierThree() {
		assertTrue(ThrusterPush.perTick(1) < ThrusterPush.perTick(2) && ThrusterPush.perTick(2) < ThrusterPush.perTick(3) && ThrusterPush.perTick(3) < ThrusterPush.perTick(4));
		assertTrue(ThrusterPush.perTick(2) < 0.08 * BodyGravity.factor(HOME) && ThrusterPush.perTick(3) > 1.2 * 0.08 * BodyGravity.factor(HOME));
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
