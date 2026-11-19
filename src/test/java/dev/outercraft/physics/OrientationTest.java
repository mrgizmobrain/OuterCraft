package dev.outercraft.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;

class OrientationTest {
	private static final BodySpec HOME = Universe.layout().home();
	private static final int R = HOME.halfWidth();
	private static final Frame TOP = HOME.frame(CubeFace.POS_Y), EAST = HOME.frame(CubeFace.POS_X), SPACE = HOME.spaceFrame();

	private static Vector3f up(Frame frame, double bx, double by, double bz, boolean onGround) {
		Vector3d plot = frame.transform().bodyToPlot(new Vector3d(bx, by, bz), new Vector3d());
		return Orientation.targetUp(frame, plot.x, plot.y, plot.z, onGround, new Vector3f());
	}

	/** An up direction given in a frame's own axes, turned into the body's axes so frames can be compared. */
	private static Vector3d inBody(Frame frame, Vector3f direction) {
		return frame.transform().directionToBody(new Vector3d(direction), new Vector3d());
	}

	@Test
	void nearTheGroundUpIsTheMapsOwnUp() {
		assertEquals(new Vector3f(0, 1, 0), up(TOP, 30, R + 2, -50, false));
		assertEquals(new Vector3f(0, 1, 0), up(EAST, R + 2, 10, 20, false));
		// Even at an edge or a corner, where "away from the center" is at 45 degrees.
		assertEquals(new Vector3f(0, 1, 0), up(TOP, R - 1, R + 5, R - 1, false));
		// And standing on something tall keeps you upright however high it is.
		assertEquals(new Vector3f(0, 1, 0), up(TOP, 150, R + 200, 0, true));
	}

	@Test
	void inSpaceUpPointsAwayFromTheCenter() {
		assertEquals(0, up(SPACE, 0, 600, 0, false).distance(0, 1, 0), 1e-6);
		assertEquals(0, up(SPACE, -600, 0, 0, false).distance(-1, 0, 0), 1e-6);
		assertEquals(0, up(SPACE, 300, -400, 0, false).distance(0.6f, -0.8f, 0), 1e-6);
	}

	@Test
	void upTurnsGraduallyOnTheWayToTheCeiling() {
		// Climbing above a point well off the middle of the top face, where the two notions of up differ.
		float previous = 1, lowest = 1;

		for (double height = R; height * height + 150 * 150 < HOME.ceilingRadius() * HOME.ceilingRadius(); height += 2) {
			Vector3f up = up(TOP, 150, height, 0, false);
			assertEquals(1, up.length(), 1e-5);
			assertTrue(Math.abs(previous - up.y) < 0.03, "up jumped at height " + height);
			previous = up.y;
			lowest = Math.min(lowest, up.y);
		}

		assertTrue(lowest < 0.95, "on the way up, up should have turned well away from the map up");
	}

	@Test
	void upIsTheSamePhysicalDirectionOnBothSidesOfTheCeiling() {
		double c = HOME.ceilingRadius();

		// Just under the ceiling in a face's map, and just over it in space, at several places.
		for (double[] d : new double[][] {{0.9, 0.3, 0.2}, {1, 0, 0}, {0.75, -0.2, 0.6}}) {
			Vector3d dir = new Vector3d(d[0], d[1], d[2]).normalize();
			Vector3d below = inBody(EAST, up(EAST, dir.x * (c - 0.01), dir.y * (c - 0.01), dir.z * (c - 0.01), false));
			Vector3d above = inBody(SPACE, up(SPACE, dir.x * (c + 0.01), dir.y * (c + 0.01), dir.z * (c + 0.01), false));
			assertEquals(0, below.distance(above), 1e-3);
			assertEquals(0, above.distance(dir), 1e-5);
		}
	}

	@Test
	void smallChangesAreFollowedExactlyAndLargeOnesEasedIn() {
		Quaternionf tilt = new Quaternionf();
		Vector3f slightlyOff = new Vector3f(0.02f, 1, 0).normalize();
		assertTrue(Orientation.steer(tilt, slightlyOff));
		assertEquals(0, tilt.transform(new Vector3f(0, 1, 0)).distance(slightlyOff), 1e-5);

		// A quarter turn takes several steps, each smaller than the last, and gets there.
		tilt.identity();
		Vector3f sideways = new Vector3f(1, 0, 0);
		assertFalse(Orientation.steer(tilt, sideways));
		float afterOne = tilt.transform(new Vector3f(0, 1, 0)).angle(sideways);
		assertTrue(afterOne < Math.toRadians(90) && afterOne > Math.toRadians(45));

		int steps = 1;

		while (!Orientation.steer(tilt, sideways)) {
			assertTrue(++steps < 40, "never arrived");
		}

		assertEquals(0, tilt.transform(new Vector3f(0, 1, 0)).distance(sideways), 1e-4);
		// Tipping over sideways (about the z axis) must not have swung the view round: z is untouched.
		assertEquals(0, tilt.transform(new Vector3f(0, 0, 1)).distance(0, 0, 1), 1e-4);
	}

	@Test
	void aViewCarriedRoundAnOrbitKeepsFacingAlongTheOrbitAndComesBackUnchanged() {
		Quaternionf tilt = new Quaternionf();
		Orientation.steer(tilt, new Vector3f(0, 1, 0));
		Vector3f forward = new Vector3f();
		int steps = 2000;

		// An orbit over the poles: up goes from +y round through +z, -y, -z and back.
		for (int i = 1; i <= steps; i++) {
			double angle = 2 * Math.PI * i / steps;
			Vector3f up = new Vector3f(0, (float) Math.cos(angle), (float) Math.sin(angle));
			assertTrue(Orientation.steer(tilt, up));
			// "Forward" started as +z, the direction of travel; it must stay the direction of travel.
			tilt.transform(forward.set(0, 0, 1));
			assertEquals(0, forward.distance(0, (float) -Math.sin(angle), (float) Math.cos(angle)), 2e-3, "at step " + i);
		}

		assertTrue(Orientation.isUpright(tilt));
		assertEquals(0, Orientation.turnAboutVertical(tilt), 0.2);
	}

	@Test
	void anUprightTiltIsJustAChangeOfYaw() {
		Quaternionf tilt = new Quaternionf().rotationY((float) Math.toRadians(37));
		assertTrue(Orientation.isUpright(tilt));
		assertEquals(37, Orientation.turnAboutVertical(tilt), 1e-3);
		assertFalse(Orientation.isUpright(new Quaternionf().rotationX(0.3f)));

		// The game's camera for a yaw and pitch, with the tilt on top, equals the camera for (yaw - 37).
		float yaw = 110, pitch = 25;
		Quaternionf tilted = new Quaternionf(tilt).mul(camera(yaw, pitch));
		Quaternionf plain = camera(yaw - 37, pitch);
		assertEquals(0, tilted.transform(new Vector3f(0, 0, -1)).distance(plain.transform(new Vector3f(0, 0, -1))), 1e-5);
		assertEquals(0, tilted.transform(new Vector3f(0, 1, 0)).distance(plain.transform(new Vector3f(0, 1, 0))), 1e-5);
	}

	private static Quaternionf camera(float yaw, float pitch) {
		return new Quaternionf().rotationYXZ((float) (Math.PI - Math.toRadians(yaw)), (float) -Math.toRadians(pitch), 0);
	}

	@Test
	void faceMapsAndSpaceAgreeAboutWhereThingsAre() {
		// Sanity check for the helpers above: the same body position through two frames.
		FaceTransform east = EAST.transform();
		Vector3d plot = east.bodyToPlot(new Vector3d(R + 10, 3, -4), new Vector3d());
		assertEquals(PlotLayout.SURFACE_Y + 10, plot.y, 1e-9);
	}
}
