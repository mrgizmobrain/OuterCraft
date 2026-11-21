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
