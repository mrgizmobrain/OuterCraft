package dev.outercraft.handoff;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Spin;

class HandoffTest {
	private static final BodySpec BODY = new BodySpec(0, "Test", 64, 1L, 0);
	private static final int R = BODY.halfWidth();
	private static final FaceTransform TOP = BODY.faceTransform(CubeFace.POS_Y);
	private static final FaceTransform EAST = BODY.faceTransform(CubeFace.POS_X);
	private static final double GROUND = PlotLayout.SURFACE_Y;

	@Test
	void standingOnAFaceStaysOnIt() {
		assertEquals(CubeFace.POS_Y, Handoff.targetFace(BODY, CubeFace.POS_Y, TOP.originX() + 10, GROUND, TOP.originZ() - 20));
		// Right at the edge, and even slightly past it, nothing happens yet.
		assertEquals(CubeFace.POS_Y, Handoff.targetFace(BODY, CubeFace.POS_Y, TOP.originX() + R, GROUND, TOP.originZ()));
		assertEquals(CubeFace.POS_Y, Handoff.targetFace(BODY, CubeFace.POS_Y, TOP.originX() + R + 0.2, GROUND, TOP.originZ()));
	}

	@Test
	void steppingClearlyPastTheEdgeSwitchesFace() {
		assertEquals(CubeFace.POS_X, Handoff.targetFace(BODY, CubeFace.POS_Y, TOP.originX() + R + 0.4, GROUND, TOP.originZ()));
		assertEquals(CubeFace.NEG_Z, Handoff.targetFace(BODY, CubeFace.POS_Y, TOP.originX(), GROUND, TOP.originZ() - R - 0.4));
		// High above the edge the boundary leans outwards at 45 degrees.
		assertEquals(CubeFace.POS_Y, Handoff.targetFace(BODY, CubeFace.POS_Y, TOP.originX() + R + 5, GROUND + 10, TOP.originZ()));
	}

	@Test
	void afterSwitchingThereIsNoImmediateSwitchBack() {
		double x = TOP.originX() + R + 0.4, z = TOP.originZ() + 3;
		Handoff.Result r = Handoff.compute(BODY, CubeFace.POS_Y, CubeFace.POS_X, x, GROUND, z, 0, 0, 0, 0, 0);
		assertEquals(CubeFace.POS_X, Handoff.targetFace(BODY, CubeFace.POS_X, r.x(), r.y(), r.z()));
	}

	@Test
	void walkingEastOffTheTopArrivesAtTheEastFacesEdgeMovingUpAndLookingUp() {
		double x = TOP.originX() + R + 0.4, z = TOP.originZ() + 3;
		// Walking east (yaw -90), looking level, with a little downward speed.
		Handoff.Result r = Handoff.compute(BODY, CubeFace.POS_Y, CubeFace.POS_X, x, GROUND, z, 0.2, -0.1, 0, -90, 0);

		// Same physical spot: 0.4 above the east face's ground, right at its edge nearest the top face.
		assertEquals(EAST.originX() - R, r.x(), 1e-9);
		assertEquals(GROUND + 0.4, r.y(), 1e-6); // some 21 million blocks out, doubles carry about 4e-9 of a block
		assertEquals(EAST.originZ() + 3, r.z(), 1e-9);

		// "East" on top is "up" on the east face; "down" on top is "away from the edge" there.
		assertEquals(0.1, r.vx(), 1e-9);
		assertEquals(0.2, r.vy(), 1e-9);
		assertEquals(0, r.vz(), 1e-9);
		assertEquals(-90, r.pitch(), 1e-4, "now looking straight up");
	}

	/**
	 * A boat crossing the top face's east edge at an angle keeps its heading: level stays level, going
	 * east toward the edge becomes going on away from it (the east face's +x), and its speed is kept.
	 */
	@Test
	void anUprightVehicleKeepsItsHeadingOverAnEdge() {
		double x = TOP.originX() + R + 0.4, z = TOP.originZ() + 3;
		Frame top = BODY.frame(CubeFace.POS_Y), east = BODY.frame(CubeFace.POS_X);

		for (float yaw : new float[] {-90, -45, -135, -60}) {
			Vector3d heading = Handoff.lookVector(yaw, 0).mul(0.4);
			Handoff.Result r = Handoff.computeUpright(top, east, x, GROUND, z, heading.x, -0.05, heading.z, yaw, 0);
			assertEquals(yaw, r.yaw(), 1e-3, "heading");
			assertEquals(0, r.pitch(), 1e-3);
			assertEquals(heading.x, r.vx(), 1e-9);
			assertEquals(-0.05, r.vy(), 1e-9);
			assertEquals(heading.z, r.vz(), 1e-9);
			// Where it is is the same as for anything else crossing.
			assertEquals(EAST.originX() - R, r.x(), 1e-9);
			assertEquals(GROUND + 0.4, r.y(), 1e-6); // some 21 million blocks out, doubles carry about 4e-9 of a block
		}

		// And back the other way, west from the east face's edge onto the top face: still level, on west.
		Handoff.Result back = Handoff.computeUpright(east, top, EAST.originX() - R - 0.4, GROUND, EAST.originZ() + 3, -0.3, 0, 0.1, 70, 0);
		assertEquals(-0.3, back.vx(), 1e-9);
		assertEquals(0, back.vy(), 1e-9);
		assertEquals(0.1, back.vz(), 1e-9);
		assertEquals(70, back.yaw(), 1e-3);

		// The same edge seen from the north: going south onto the top face from the north face's map.
		Frame north = BODY.frame(CubeFace.NEG_Z);
		Vector3d folded = Handoff.fold(top, north, new Vector3d(0.2, 0, -0.3), new Vector3d());
		assertEquals(0, folded.y, 1e-9, "level stays level");
		assertEquals(Math.hypot(0.2, 0.3), folded.length(), 1e-9);
	}

	@Test
	void lookDirectionSurvivesTheRoundTripThroughYawAndPitch() {
		for (float yaw = -170; yaw <= 180; yaw += 35) {
			for (float pitch = -80; pitch <= 80; pitch += 40) {
				Vector3d look = Handoff.lookVector(yaw, pitch);
				assertEquals(yaw, Handoff.yawOf(look), 1e-3);
				assertEquals(pitch, Handoff.pitchOf(look), 1e-3);
			}
		}
	}

	@Test
	void risingThroughTheCeilingMovesIntoSpaceAndSinkingBackReturnsToTheFaceBelow() {
		Frame top = BODY.frame(CubeFace.POS_Y), east = BODY.frame(CubeFace.POS_X), space = BODY.spaceFrame();
		double ceiling = BODY.ceilingRadius();

		// Straight above the top face: still the top face just under the ceiling, space just over it.
		assertEquals(top, Handoff.target(top, TOP.originX(), TOP.originY() + ceiling - 0.5, TOP.originZ(), 0));
		assertEquals(top, Handoff.target(top, TOP.originX(), TOP.originY() + ceiling + 0.5, TOP.originZ(), 0));
		assertEquals(space, Handoff.target(top, TOP.originX(), TOP.originY() + ceiling + 1.5, TOP.originZ(), 0));

		// The ceiling is a sphere: off to the side it is reached at a lower height above the face.
		assertEquals(space, Handoff.target(top, TOP.originX() + 100, TOP.originY() + ceiling - 20, TOP.originZ(), 0));

		// From space, each side of the body leads down to its own face; just above the ceiling leads nowhere.
		FaceTransform s = BODY.spaceTransform();
		assertEquals(space, Handoff.target(space, s.originX(), s.originY() + ceiling - 0.5, s.originZ(), 0));
		assertEquals(top, Handoff.target(space, s.originX(), s.originY() + ceiling - 1.5, s.originZ(), 0));
		assertEquals(east, Handoff.target(space, s.originX() + ceiling - 1.5, s.originY(), s.originZ(), 0));
		assertEquals(BODY.frame(CubeFace.NEG_Y), Handoff.target(space, s.originX() + 5, s.originY() - ceiling + 2, s.originZ() + 5, 0));
		assertEquals(space, Handoff.target(space, s.originX() + 5000, s.originY() - 3000, s.originZ() + 70, 0));
	}

	@Test
	void aTripThroughSpaceKeepsPositionAndSpeed() {
		Frame east = BODY.frame(CubeFace.POS_X), space = BODY.spaceFrame();
		// Rising from the east face (its "up" is the planet's +x) with some sideways drift.
		double x = EAST.originX() + 3, y = EAST.originY() + BODY.ceilingRadius() + 2, z = EAST.originZ() - 7;
		Handoff.Result up = Handoff.compute(east, space, x, y, z, 0.1, 0.9, -0.2, 0, 0, 0);
		FaceTransform s = BODY.spaceTransform();

		// In space the planet's own axes are used: the climb is now motion along +x.
		assertEquals(BODY.ceilingRadius() + 2, up.x() - s.originX(), 1e-9);
		assertEquals(0.9, up.vx(), 1e-9);
		assertEquals(space, Handoff.target(space, up.x(), up.y(), up.z(), 0));

		Handoff.Result down = Handoff.compute(space, east, up.x(), up.y(), up.z(), up.vx(), up.vy(), up.vz(), up.yaw(), up.pitch(), 0);
		assertEquals(x, down.x(), 1e-9);
		assertEquals(y, down.y(), 1e-9);
		assertEquals(z, down.z(), 1e-9);
		assertEquals(0.1, down.vx(), 1e-9);
		assertEquals(0.9, down.vy(), 1e-9);
		assertEquals(-0.2, down.vz(), 1e-9);
	}

	@Test
	void lookingAlongTheEdgeKeepsLookingAlongTheEdge() {
		// Facing south (yaw 0, +z) while sidestepping off the east edge: +z is shared by both faces.
		Handoff.Result r = Handoff.compute(BODY, CubeFace.POS_Y, CubeFace.POS_X, TOP.originX() + R + 0.4, GROUND, TOP.originZ(), 0, 0, 0, 0, 0);
		assertEquals(0, r.yaw(), 1e-4);
		assertEquals(0, r.pitch(), 1e-4);
	}

	/** The same body, turning once every 20 minutes. */
	private static final BodySpec TURNING = BODY.withSpin(new Spin(2 * Math.PI / 24000, 0.4));

	@Test
	void onATurningPlanetGoingUpAndComingBackDownIsAnExactRoundTrip() {
		Frame east = TURNING.frame(CubeFace.POS_X), space = TURNING.spaceFrame();
		double x = EAST.originX() + 3, y = EAST.originY() + TURNING.ceilingRadius() + 2, z = EAST.originZ() - 7;

		for (double t : new double[] {0, 1234.5, 6000, 1e7 + 17}) {
			Handoff.Result up = Handoff.compute(east, space, x, y, z, 0.1, 0.9, -0.2, 30, -20, t);
			assertEquals(space, Handoff.target(space, up.x(), up.y(), up.z(), t));
			assertEquals(Math.sqrt(Math.pow(TURNING.ceilingRadius() + 2, 2) + 3 * 3 + 7 * 7), Math.sqrt(Math.pow(up.x() - SPACE.originX(), 2) + Math.pow(up.y() - SPACE.originY(), 2)
					+ Math.pow(up.z() - SPACE.originZ(), 2)), 1e-6, "the same distance from the center");

			Handoff.Result down = Handoff.compute(space, east, up.x(), up.y(), up.z(), up.vx(), up.vy(), up.vz(), up.yaw(), up.pitch(), t);
			assertEquals(x, down.x(), 1e-6);
			assertEquals(y, down.y(), 1e-6);
			assertEquals(z, down.z(), 1e-6);
			assertEquals(0.1, down.vx(), 1e-9);
			assertEquals(0.9, down.vy(), 1e-9);
			assertEquals(-0.2, down.vz(), 1e-9);
			assertEquals(30, down.yaw(), 1e-3);
			assertEquals(-20, down.pitch(), 1e-3);
		}
	}

	@Test
	void standingStillOnATurningPlanetIsReallyMovingWithIt() {
		Frame top = TURNING.frame(CubeFace.POS_Y), space = TURNING.spaceFrame();
		double x = TOP.originX() + 20, y = TOP.originY() + TURNING.ceilingRadius() + 2, z = TOP.originZ() - 30;
		double t = 5000;
		// Hovering still over the ground just above the ceiling: in space, carried round at the ground's speed there.
		Handoff.Result up = Handoff.compute(top, space, x, y, z, 0, 0, 0, 0, 0, t);
		Vector3d offset = new Vector3d(up.x() - SPACE.originX(), up.y() - SPACE.originY(), up.z() - SPACE.originZ());
		Vector3d carried = TURNING.spin().groundVelocity(offset, new Vector3d());
		assertEquals(0, carried.distance(up.vx(), up.vy(), up.vz()), 1e-9);
		assertEquals(TURNING.spin().rate() * offset.length() * Math.sin(offset.angle(new Vector3d(Spin.AXIS))), carried.length(), 1e-9);

		// A tick later, the point the body has carried there is still the same spot over the ground.
		Handoff.Result down = Handoff.compute(space, top, up.x() + up.vx(), up.y() + up.vy(), up.z() + up.vz(), up.vx(), up.vy(), up.vz(), 0, 0, t + 1);
		assertEquals(0, new Vector3d(x, y, z).distance(down.x(), down.y(), down.z()), 0.01);
		assertEquals(0, new Vector3d(down.vx(), down.vy(), down.vz()).length(), 0.001);
	}

	@Test
	void comingDownFromSpaceLandsOnTheFaceBelowAsTheBodyHasTurned() {
		Frame space = TURNING.spaceFrame();
		// Half a turn later, what was over the top face's diagonal end is over the opposite side.
		Vector3d over = new Vector3d(Spin.AXIS).cross(new Vector3d(0, 1, 0)).cross(new Vector3d(Spin.AXIS)).normalize().mul(TURNING.ceilingRadius() - 5);
		double t0 = -TURNING.spin().phase() / TURNING.spin().rate();
		Frame first = Handoff.target(space, SPACE.originX() + over.x, SPACE.originY() + over.y, SPACE.originZ() + over.z, t0);
		Frame later = Handoff.target(space, SPACE.originX() + over.x, SPACE.originY() + over.y, SPACE.originZ() + over.z, t0 + 12000);
		assertEquals(TURNING.frame(CubeFace.POS_Y), first);
		assertEquals(TURNING.frame(CubeFace.NEG_Y), later);
	}

	@Test
	void theViewTurnsWithTheBody() {
		Frame top = TURNING.frame(CubeFace.POS_Y), space = TURNING.spaceFrame();

		for (double t : new double[] {0, 777, 9000}) {
			Matrix3d turn = Handoff.turn(top, space, t, new Matrix3d());
			Vector3d look = Handoff.lookVector(40, 10);
			Handoff.Result r = Handoff.compute(top, space, TOP.originX(), TOP.originY() + TURNING.ceilingRadius() + 2, TOP.originZ(), 0, 0, 0, 40, 10, t);
			assertEquals(0, turn.transform(look).distance(Handoff.lookVector(r.yaw(), r.pitch())), 1e-5);
		}
	}

	private static final FaceTransform SPACE = TURNING.spaceTransform();
}
