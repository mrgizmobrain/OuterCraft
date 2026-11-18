package dev.outercraft.handoff;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlotLayout;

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
		assertEquals(GROUND + 0.4, r.y(), 1e-9);
		assertEquals(EAST.originZ() + 3, r.z(), 1e-9);

		// "East" on top is "up" on the east face; "down" on top is "away from the edge" there.
		assertEquals(0.1, r.vx(), 1e-9);
		assertEquals(0.2, r.vy(), 1e-9);
		assertEquals(0, r.vz(), 1e-9);
		assertEquals(-90, r.pitch(), 1e-4, "now looking straight up");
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
		assertEquals(top, Handoff.target(top, TOP.originX(), TOP.originY() + ceiling - 0.5, TOP.originZ()));
		assertEquals(top, Handoff.target(top, TOP.originX(), TOP.originY() + ceiling + 0.5, TOP.originZ()));
		assertEquals(space, Handoff.target(top, TOP.originX(), TOP.originY() + ceiling + 1.5, TOP.originZ()));

		// The ceiling is a sphere: off to the side it is reached at a lower height above the face.
		assertEquals(space, Handoff.target(top, TOP.originX() + 100, TOP.originY() + ceiling - 20, TOP.originZ()));

		// From space, each side of the body leads down to its own face; just above the ceiling leads nowhere.
		FaceTransform s = BODY.spaceTransform();
		assertEquals(space, Handoff.target(space, s.originX(), s.originY() + ceiling - 0.5, s.originZ()));
		assertEquals(top, Handoff.target(space, s.originX(), s.originY() + ceiling - 1.5, s.originZ()));
		assertEquals(east, Handoff.target(space, s.originX() + ceiling - 1.5, s.originY(), s.originZ()));
		assertEquals(BODY.frame(CubeFace.NEG_Y), Handoff.target(space, s.originX() + 5, s.originY() - ceiling + 2, s.originZ() + 5));
		assertEquals(space, Handoff.target(space, s.originX() + 5000, s.originY() - 3000, s.originZ() + 70));
	}

	@Test
	void aTripThroughSpaceKeepsPositionAndSpeed() {
		Frame east = BODY.frame(CubeFace.POS_X), space = BODY.spaceFrame();
		// Rising from the east face (its "up" is the planet's +x) with some sideways drift.
		double x = EAST.originX() + 3, y = EAST.originY() + BODY.ceilingRadius() + 2, z = EAST.originZ() - 7;
		Handoff.Result up = Handoff.compute(east, space, x, y, z, 0.1, 0.9, -0.2, 0, 0);
		FaceTransform s = BODY.spaceTransform();

		// In space the planet's own axes are used: the climb is now motion along +x.
		assertEquals(BODY.ceilingRadius() + 2, up.x() - s.originX(), 1e-9);
		assertEquals(0.9, up.vx(), 1e-9);
		assertEquals(space, Handoff.target(space, up.x(), up.y(), up.z()));

		Handoff.Result down = Handoff.compute(space, east, up.x(), up.y(), up.z(), up.vx(), up.vy(), up.vz(), up.yaw(), up.pitch());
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
}
