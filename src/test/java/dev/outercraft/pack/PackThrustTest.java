package dev.outercraft.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.minecraft.world.phys.Vec3;

/** The thruster pack's push and brake. */
class PackThrustTest {
	private static final Vec3 FORWARD = new Vec3(0, 0.6, 0.8), UP = new Vec3(0, 0.8, -0.6), LEFT = UP.cross(FORWARD);
	private static final double MAX = 3;

	private static Vec3 step(Vec3 v, ThrusterPack.Keys keys) {
		return ThrusterPack.step(v, FORWARD, LEFT, UP, keys, MAX);
	}

	@Test
	void itPushesAlongTheWearersOwnAxes() {
		Vec3 forward = step(Vec3.ZERO, new ThrusterPack.Keys(1, 0, 0, false, false));
		assertEquals(0, forward.distanceTo(FORWARD.scale(ThrusterPack.THRUST)), 1e-12);
		Vec3 down = step(Vec3.ZERO, new ThrusterPack.Keys(0, 0, -1, false, false));
		assertEquals(0, down.distanceTo(UP.scale(-ThrusterPack.THRUST)), 1e-12);
		Vec3 left = step(Vec3.ZERO, new ThrusterPack.Keys(0, 1, 0, false, false));
		assertEquals(0, left.distanceTo(LEFT.scale(ThrusterPack.THRUST)), 1e-12);
		// Sprinting doubles it; two keys at once are no stronger than one.
		assertEquals(2 * ThrusterPack.THRUST, step(Vec3.ZERO, new ThrusterPack.Keys(-1, 0, 0, true, false)).length(), 1e-12);
		assertEquals(ThrusterPack.THRUST, step(Vec3.ZERO, new ThrusterPack.Keys(1, -1, 1, false, false)).length(), 1e-12);
	}

	@Test
	void itNeverPushesPastRocketSpeed() {
		Vec3 nearlyThere = FORWARD.scale(MAX - 0.005);
		assertEquals(MAX, step(nearlyThere, new ThrusterPack.Keys(1, 0, 0, true, false)).length(), 1e-12);

		// Already faster (thrown by something else): pushing on does not go faster still, but it can turn and slow.
		Vec3 fast = FORWARD.scale(MAX + 1);
		assertEquals(fast.length(), step(fast, new ThrusterPack.Keys(1, 0, 0, false, false)).length(), 1e-12);
		Vec3 turned = step(fast, new ThrusterPack.Keys(0, 0, 1, false, false));
		assertTrue(turned.length() <= fast.length() + 1e-12 && turned.dot(UP) > 0);
		assertTrue(step(fast, new ThrusterPack.Keys(-1, 0, 0, false, false)).length() < fast.length());
	}

	/**
	 * Holding jump on Cradle (gravity 0.08, the game's drag), the pack climbs, as a tier III Thruster does (since 2026-12-25; until
	 * then it only stretched jumps); on a world pulling half as hard again it only stretches a jump. And it catches a fall:
	 * from 40 blocks up, with jump held from some way above the ground, one lands softly.
	 */
	@Test
	void theLiftClimbsFromCradleAndCatchesFalls() {
		double v = 0.42, height = 0, heavy = 0.42, over = 0;

		for (int tick = 0; tick < 200; tick++) {
			v = (ThrusterPack.lift(new Vec3(0, v, 0), MAX).y - 0.08) * 0.98;
			height += v;
			heavy = (ThrusterPack.lift(new Vec3(0, heavy, 0), MAX).y - 0.12) * 0.98;
			over += heavy;
		}

		System.out.printf("Lifting from a jump for ten seconds: on Cradle up %.1f blocks, rising %.3f a tick; on a world of 1.5 g at %.1f, %.3f a tick%n", height, v, over, heavy);
		assertTrue(v > 0.7 && height > 120, "it should climb on from Cradle: " + height + ", rising " + v);
		assertTrue(heavy < 0, "but not from the heaviest worlds: " + heavy);

		double fall = 0, up = 40;

		while (up > 0 && fall <= 0) {
			fall = ((up < 27 ? ThrusterPack.lift(new Vec3(0, fall, 0), MAX).y : fall) - 0.08) * 0.98;
			up += fall;
		}

		System.out.printf("A fall of 40 blocks caught from 27 up: at rest, or down, %.1f blocks up at %.3f a tick%n", up, fall);
		assertTrue(up < 6 && ThrusterPack.fallFor(-fall, 1) < 3, "it should be slow enough by the ground to land softly: " + fall + " at " + up);
	}

	/**
	 * Hovering, the movement keys push along the ground the way the player faces (as the game turns
	 * walking: yaw 0 faces +z, 90 faces -x, and left of +z is +x), diagonals no harder, sprinting twice
	 * as hard; sneak pushes down as hard as jump lifts. Held forward in the air, it settles at about
	 * twice sprinting speed.
	 */
	@Test
	void hoveringSteersAlongTheGround() {
		ThrusterPack.Keys forward = new ThrusterPack.Keys(1, 0, 0, false, false);
		assertEquals(0, ThrusterPack.hover(Vec3.ZERO, forward, 0, MAX).distanceTo(new Vec3(0, 0, ThrusterPack.STEER)), 1e-12);
		assertEquals(0, ThrusterPack.hover(Vec3.ZERO, forward, 90, MAX).distanceTo(new Vec3(-ThrusterPack.STEER, 0, 0)), 1e-12);
		assertEquals(0, ThrusterPack.hover(Vec3.ZERO, new ThrusterPack.Keys(0, 1, 0, false, false), 0, MAX).distanceTo(new Vec3(ThrusterPack.STEER, 0, 0)), 1e-12);
		assertEquals(ThrusterPack.STEER, ThrusterPack.hover(Vec3.ZERO, new ThrusterPack.Keys(1, 1, 0, false, false), 30, MAX).length(), 1e-12);
		assertEquals(2 * ThrusterPack.STEER, ThrusterPack.hover(Vec3.ZERO, new ThrusterPack.Keys(1, 0, 0, true, false), 0, MAX).length(), 1e-12);
		assertEquals(-ThrusterPack.LIFT, ThrusterPack.hover(Vec3.ZERO, new ThrusterPack.Keys(0, 0, -1, false, false), 0, MAX).y, 1e-12);
		assertEquals(2, ThrusterPack.hoverBurn(new ThrusterPack.Keys(1, 0, 1, true, false)));
		assertEquals(1, ThrusterPack.hoverBurn(new ThrusterPack.Keys(0, 0, 1, true, false)));

		// The game's own drag in the air (0.91) and steering (0.02 a tick), with the pack's push.
		double speed = 0;

		for (int tick = 0; tick < 200; tick++) {
			speed = (ThrusterPack.hover(new Vec3(0, 0, speed), forward, 0, MAX).z + 0.02) * 0.91;
		}

		assertTrue(speed > 0.5 && speed < 0.75, "hovering forward should settle at about twice sprinting speed (0.28): " + speed);
	}

	/** A fall counts as far as one to its speed: harder the faster, and as hard on a heavy world for the same speed. */
	@Test
	void aSlowedFallCountsAsAShortOne() {
		assertEquals(0, ThrusterPack.fallFor(-0.5, 1));
		assertEquals(1.5625, ThrusterPack.fallFor(0.5, 1), 1e-12);
		assertEquals(4 * ThrusterPack.fallFor(0.5, 1), ThrusterPack.fallFor(1, 1), 1e-12);
		// Damage is the fall times the world's pull, so the same speed counts the same everywhere.
		assertEquals(ThrusterPack.fallFor(1, 1), 2 * ThrusterPack.fallFor(1, 2), 1e-12);
	}

	@Test
	void theBrakeStopsWithoutGoingBackwards() {
		Vec3 v = new Vec3(0.7, -0.3, 0.2);
		int ticks = 0;

		while (v.lengthSqr() > 0) {
			Vec3 next = step(v, new ThrusterPack.Keys(0, 0, 0, false, true));
			assertTrue(next.dot(v) >= 0, "never reverses");
			assertEquals(Math.max(0, v.length() - ThrusterPack.BRAKE), next.length(), 1e-12);
			v = next;
			assertTrue(++ticks < 100);
		}

		assertEquals(Math.ceil(new Vec3(0.7, -0.3, 0.2).length() / ThrusterPack.BRAKE), ticks, 1);
		assertEquals(Vec3.ZERO, step(new Vec3(0.01, 0, 0), new ThrusterPack.Keys(0, 0, 0, false, true)));
	}

	@Test
	void sprintingBurnsTwiceAsFast() {
		assertEquals(0, ThrusterPack.Keys.NONE.burn());
		assertEquals(1, new ThrusterPack.Keys(1, 0, 0, false, false).burn());
		assertEquals(2, new ThrusterPack.Keys(1, 0, 0, true, false).burn());
		assertEquals(1, new ThrusterPack.Keys(0, 0, 0, true, true).burn(), "braking alone is not sped up by sprinting");
	}
}
