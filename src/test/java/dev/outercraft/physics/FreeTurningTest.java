package dev.outercraft.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import dev.outercraft.handoff.Handoff;

/** Turning the view freely while weightless, and folding it back into a tilt and a yaw and pitch. */
class FreeTurningTest {
	private static void assertClose(Vector3f expected, Vector3f actual, String what) {
		assertTrue(expected.distance(actual) < 1e-4f, what + ": expected " + expected + ", got " + actual);
	}

	private static Vector3f forward(Quaternionf view) {
		return Orientation.forwardOf(view, new Vector3f());
	}

	private static Vector3f up(Quaternionf view) {
		return Orientation.upOf(view, new Vector3f());
	}

	@Test
	void theCameraLooksWhereTheGameSaysAndBack() {
		for (float yaw = -180; yaw < 180; yaw += 37) {
			for (float pitch = -85; pitch <= 85; pitch += 17) {
				Vector3d look = Handoff.lookVector(yaw, pitch);
				assertClose(new Vector3f((float) look.x, (float) look.y, (float) look.z), forward(Orientation.cameraRotation(yaw, pitch, new Quaternionf())), yaw + ", " + pitch);
				float[] back = Orientation.yawAndPitch(forward(Orientation.cameraRotation(yaw, pitch, new Quaternionf())));
				assertEquals(0, Math.IEEEremainder(back[0] - yaw, 360), 1e-3, "yaw " + yaw);
				assertEquals(pitch, back[1], 1e-3);
			}
		}
	}

	@Test
	void lookingUpPastStraightUpCarriesOnOver() {
		Quaternionf view = Orientation.cameraRotation(30, 0, new Quaternionf());
		Vector3f ahead = forward(view);

		// Twelve tugs of the mouse upward, 10 degrees each: 120 degrees in all.
		for (int i = 0; i < 12; i++) {
			Orientation.turn(view, 0, -10);
		}

		Vector3f expected = new Vector3f(ahead).mul((float) Math.cos(Math.toRadians(120))).add(0, (float) Math.sin(Math.toRadians(120)), 0);
		assertClose(expected, forward(view), "over the top, looking up and back");
		assertEquals(-0.5f, up(view).y, 1e-4f, "upside down by half");
		float[] look = Orientation.yawAndPitch(forward(view));
		assertEquals(-150, look[0], 1e-3);
		assertEquals(-60, look[1], 1e-3);
	}

	@Test
	void rollingKeepsTheLookAndTurnsUpTowardTheRight() {
		Quaternionf view = Orientation.cameraRotation(20, -35, new Quaternionf());
		Vector3f ahead = forward(view), upBefore = up(view), right = view.transform(new Vector3f(1, 0, 0));
		Orientation.roll(view, 30);
		assertClose(ahead, forward(view), "the look");
		assertEquals(Math.toRadians(30), upBefore.angle(up(view)), 1e-4);
		assertTrue(up(view).dot(right) > 0.4f, "up leans to the right");

		// Turning the mouse now turns about the rolled up.
		Orientation.turn(view, 25, 0);
		assertEquals(0, forward(view).dot(up(view)), 1e-5f);
		assertEquals(Math.toRadians(25), ahead.angle(forward(view)), 1e-4);
	}

	@Test
	void aTiltAndTheYawAndPitchOfTheLookMakeUpTheView() {
		Quaternionf view = Orientation.cameraRotation(-70, 50, new Quaternionf());
		Orientation.roll(Orientation.turn(view, 40, -150), -65);
		float[] look = Orientation.yawAndPitch(forward(view));
		Quaternionf tilt = Orientation.tiltFor(view, look[0], look[1], new Quaternionf());
		Quaternionf rebuilt = new Quaternionf(tilt).mul(Orientation.cameraRotation(look[0], look[1], new Quaternionf()));
		assertClose(forward(view), forward(rebuilt), "forward");
		assertClose(up(view), up(rebuilt), "up");
		// What is left over is only a roll about the look.
		assertClose(forward(view), tilt.transform(forward(view)), "the tilt keeps the look");
	}

	@Test
	void foldingBackKeepsTheViewAndLevelsWhereItCan() {
		Vector3f[] ups = {new Vector3f(0, 1, 0), new Vector3f(1, 0, 0), new Vector3f(0.3f, -0.8f, 0.5f).normalize(), new Vector3f(0, -1, 0)};

		for (Vector3f wanted : ups) {
			for (int k = 0; k < 24; k++) {
				Quaternionf view = Orientation.cameraRotation(k * 47, k * 13 % 170 - 85, new Quaternionf());
				Orientation.roll(Orientation.turn(view, k * 31, k * 23), k * 41);
				Quaternionf tilt = new Quaternionf();
				float[] look = Orientation.fold(view, wanted, tilt);
				assertTrue(Math.abs(look[1]) <= Orientation.FOLDED_PITCH, "pitch " + look[1]);
				Quaternionf rebuilt = new Quaternionf(tilt).mul(Orientation.cameraRotation(look[0], look[1], new Quaternionf()));
				assertClose(forward(view), forward(rebuilt), "the look, folded toward " + wanted);
				assertClose(up(view), up(rebuilt), "the view's up, folded toward " + wanted);
			}

			// A view that is already level with that up folds into exactly that tilt.
			Quaternionf level = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), wanted).mul(Orientation.cameraRotation(35, 20, new Quaternionf()));
			Quaternionf tilt = new Quaternionf();
			float[] look = Orientation.fold(level, wanted, tilt);
			assertClose(wanted, tilt.transform(new Vector3f(0, 1, 0)), "level stays level");
			assertEquals(35, look[0], 1e-3);
			assertEquals(20, look[1], 1e-3);
		}
	}
}
