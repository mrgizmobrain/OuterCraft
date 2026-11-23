package dev.outercraft.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.minecraft.world.phys.Vec3;

/** The rocket pack's push and brake. */
class PackThrustTest {
	private static final Vec3 FORWARD = new Vec3(0, 0.6, 0.8), UP = new Vec3(0, 0.8, -0.6), LEFT = UP.cross(FORWARD);
	private static final double MAX = 3;

	private static Vec3 step(Vec3 v, RocketPack.Keys keys) {
		return RocketPack.step(v, FORWARD, LEFT, UP, keys, MAX);
	}

	@Test
	void itPushesAlongTheWearersOwnAxes() {
		Vec3 forward = step(Vec3.ZERO, new RocketPack.Keys(1, 0, 0, false, false));
		assertEquals(0, forward.distanceTo(FORWARD.scale(RocketPack.THRUST)), 1e-12);
		Vec3 down = step(Vec3.ZERO, new RocketPack.Keys(0, 0, -1, false, false));
		assertEquals(0, down.distanceTo(UP.scale(-RocketPack.THRUST)), 1e-12);
		Vec3 left = step(Vec3.ZERO, new RocketPack.Keys(0, 1, 0, false, false));
		assertEquals(0, left.distanceTo(LEFT.scale(RocketPack.THRUST)), 1e-12);
		// Sprinting doubles it; two keys at once are no stronger than one.
		assertEquals(2 * RocketPack.THRUST, step(Vec3.ZERO, new RocketPack.Keys(-1, 0, 0, true, false)).length(), 1e-12);
		assertEquals(RocketPack.THRUST, step(Vec3.ZERO, new RocketPack.Keys(1, -1, 1, false, false)).length(), 1e-12);
	}

	@Test
	void itNeverPushesPastRocketSpeed() {
		Vec3 nearlyThere = FORWARD.scale(MAX - 0.005);
		assertEquals(MAX, step(nearlyThere, new RocketPack.Keys(1, 0, 0, true, false)).length(), 1e-12);

		// Already faster (thrown by something else): pushing on does not go faster still, but it can turn and slow.
		Vec3 fast = FORWARD.scale(MAX + 1);
		assertEquals(fast.length(), step(fast, new RocketPack.Keys(1, 0, 0, false, false)).length(), 1e-12);
		Vec3 turned = step(fast, new RocketPack.Keys(0, 0, 1, false, false));
		assertTrue(turned.length() <= fast.length() + 1e-12 && turned.dot(UP) > 0);
		assertTrue(step(fast, new RocketPack.Keys(-1, 0, 0, false, false)).length() < fast.length());
	}

	/**
	 * Holding jump on Cradle's ground (gravity 0.08, the game's drag): a jump goes about nine blocks
	 * high, then comes down slowly enough to land softly, and never climbs away; on a world pulling a
	 * third as hard it climbs on.
	 */
	@Test
	void theLiftStretchesJumpsButCannotLeaveCradle() {
		double v = 0.42, height = 0, peak = 0;

		for (int tick = 0; tick < 400; tick++) {
			v = (RocketPack.lift(new Vec3(0, v, 0), MAX).y - 0.08) * 0.98;
			height += v;
			peak = Math.max(peak, height);
		}

		System.out.printf("Lifting from a jump on Cradle: up %.1f blocks, then down at %.3f blocks a tick%n", peak, -v);
		assertTrue(peak > 6 && peak < 14, "a lifted jump should go about a dozen blocks: " + peak);
		assertTrue(v < 0 && RocketPack.fallFor(-v, 1) < 3, "it should come down slowly enough to land softly: " + v);

		double light = 0.42;

		for (int tick = 0; tick < 100; tick++) {
			light = (RocketPack.lift(new Vec3(0, light, 0), MAX).y - 0.08 / 3) * 0.98;
		}

		assertTrue(light > 1, "on a light world it should climb on: " + light);
	}

	/**
	 * Hovering, the movement keys push along the ground the way the player faces (as the game turns
	 * walking: yaw 0 faces +z, 90 faces -x, and left of +z is +x), diagonals no harder, sprinting twice
	 * as hard; sneak pushes down as hard as jump lifts. Held forward in the air, it settles at about
	 * twice sprinting speed.
	 */
	@Test
	void hoveringSteersAlongTheGround() {
		RocketPack.Keys forward = new RocketPack.Keys(1, 0, 0, false, false);
		assertEquals(0, RocketPack.hover(Vec3.ZERO, forward, 0, MAX).distanceTo(new Vec3(0, 0, RocketPack.STEER)), 1e-12);
		assertEquals(0, RocketPack.hover(Vec3.ZERO, forward, 90, MAX).distanceTo(new Vec3(-RocketPack.STEER, 0, 0)), 1e-12);
		assertEquals(0, RocketPack.hover(Vec3.ZERO, new RocketPack.Keys(0, 1, 0, false, false), 0, MAX).distanceTo(new Vec3(RocketPack.STEER, 0, 0)), 1e-12);
		assertEquals(RocketPack.STEER, RocketPack.hover(Vec3.ZERO, new RocketPack.Keys(1, 1, 0, false, false), 30, MAX).length(), 1e-12);
		assertEquals(2 * RocketPack.STEER, RocketPack.hover(Vec3.ZERO, new RocketPack.Keys(1, 0, 0, true, false), 0, MAX).length(), 1e-12);
		assertEquals(-RocketPack.LIFT, RocketPack.hover(Vec3.ZERO, new RocketPack.Keys(0, 0, -1, false, false), 0, MAX).y, 1e-12);
		assertEquals(2, RocketPack.hoverBurn(new RocketPack.Keys(1, 0, 1, true, false)));
		assertEquals(1, RocketPack.hoverBurn(new RocketPack.Keys(0, 0, 1, true, false)));

		// The game's own drag in the air (0.91) and steering (0.02 a tick), with the pack's push.
		double speed = 0;

		for (int tick = 0; tick < 200; tick++) {
			speed = (RocketPack.hover(new Vec3(0, 0, speed), forward, 0, MAX).z + 0.02) * 0.91;
		}

		assertTrue(speed > 0.5 && speed < 0.75, "hovering forward should settle at about twice sprinting speed (0.28): " + speed);
	}

	/** A fall counts as far as one to its speed: harder the faster, and as hard on a heavy world for the same speed. */
	@Test
	void aSlowedFallCountsAsAShortOne() {
		assertEquals(0, RocketPack.fallFor(-0.5, 1));
		assertEquals(1.5625, RocketPack.fallFor(0.5, 1), 1e-12);
		assertEquals(4 * RocketPack.fallFor(0.5, 1), RocketPack.fallFor(1, 1), 1e-12);
		// Damage is the fall times the world's pull, so the same speed counts the same everywhere.
		assertEquals(RocketPack.fallFor(1, 1), 2 * RocketPack.fallFor(1, 2), 1e-12);
	}

	@Test
	void theBrakeStopsWithoutGoingBackwards() {
		Vec3 v = new Vec3(0.7, -0.3, 0.2);
		int ticks = 0;

		while (v.lengthSqr() > 0) {
			Vec3 next = step(v, new RocketPack.Keys(0, 0, 0, false, true));
			assertTrue(next.dot(v) >= 0, "never reverses");
			assertEquals(Math.max(0, v.length() - RocketPack.BRAKE), next.length(), 1e-12);
			v = next;
			assertTrue(++ticks < 100);
		}

		assertEquals(Math.ceil(new Vec3(0.7, -0.3, 0.2).length() / RocketPack.BRAKE), ticks, 1);
		assertEquals(Vec3.ZERO, step(new Vec3(0.01, 0, 0), new RocketPack.Keys(0, 0, 0, false, true)));
	}

	@Test
	void sprintingBurnsTwiceAsFast() {
		assertEquals(0, RocketPack.Keys.NONE.burn());
		assertEquals(1, new RocketPack.Keys(1, 0, 0, false, false).burn());
		assertEquals(2, new RocketPack.Keys(1, 0, 0, true, false).burn());
		assertEquals(1, new RocketPack.Keys(0, 0, 0, true, true).burn(), "braking alone is not sped up by sprinting");
	}
}
