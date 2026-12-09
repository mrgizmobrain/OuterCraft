package dev.outercraft.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;

class EdgeLeanTest {
	private static final BodySpec HOME = Universe.forSeed(42).home();
	private static final int R = HOME.halfWidth();

	/** The lean's up at a point (body coordinates), asked in a face's map, given back in body axes; null for none. */
	private static Vector3d leanAt(CubeFace face, double bx, double by, double bz) {
		Frame frame = HOME.frame(face);
		Vector3d plot = frame.transform().bodyToPlot(new Vector3d(bx, by, bz), new Vector3d());
		Vector3f up = new Vector3f();

		if (!Orientation.edgeUp(frame, plot.x, plot.y, plot.z, up)) {
			return null;
		}

		return frame.transform().directionToBody(new Vector3d(up.x, up.y, up.z), new Vector3d());
	}

	@Test
	void noLeanAwayFromEdges() {
		assertTrue(leanAt(CubeFace.POS_Y, 0, R + 40, 0) == null, "in the middle of a face the view should not lean");
		assertTrue(leanAt(CubeFace.POS_Y, R - 10, R + 40, 0) == null, "well short of an edge the view should not lean");
		int deep = R - dev.outercraft.worldgen.PlanetTerrain.of(HOME).maxDepth() - 5;
		assertTrue(leanAt(CubeFace.POS_Y, deep, deep, 0) == null, "underground, on the boundary in the rock, the view should not lean");
	}

	/** Over the edge between the top and east faces: from upright on the top to upright on the east, smoothly, halfway at the boundary. */
	@Test
	void turnsSmoothlyOverAnEdge() {
		double height = R + dev.outercraft.worldgen.PlanetTerrain.of(HOME).maxRise() + 3, before = 0;

		for (double x = height - 4; x <= height + 4; x += 0.05) {
			// Asked in whichever map holds the point (past the boundary the east face's), as the player would be.
			CubeFace face = x < height ? CubeFace.POS_Y : CubeFace.POS_X;
			Vector3d up = leanAt(face, x, height, 0);
			double angle = up == null ? (x < height ? 0 : 90) : Math.toDegrees(Math.atan2(up.x, up.y));
			assertTrue(angle >= before - 1e-6, "the lean should only go on over the edge, at " + (x - height) + ": " + before + " then " + angle);
			assertTrue(angle - before < 3.5, "the lean should turn smoothly, not jump, at " + (x - height) + ": " + before + " then " + angle);
			before = angle;
		}

		assertEquals(45, Math.toDegrees(Math.atan2(leanAt(CubeFace.POS_Y, height, height, 0).x, leanAt(CubeFace.POS_Y, height, height, 0).y)), 1e-6, "halfway at the boundary");
		assertFalse(leanAt(CubeFace.POS_Y, height - Orientation.EDGE_LEAN - 0.01, height, 0) != null, "no lean short of the band");
	}

	/** The same physical up whichever face's map it is asked in, so changing face changes nothing seen. */
	@Test
	void sameFromEitherFace() {
		double height = R + dev.outercraft.worldgen.PlanetTerrain.of(HOME).maxRise() + 3;

		for (double past : new double[] {-0.9, -0.3, 0, 0.3, 0.8}) {
			Vector3d fromTop = leanAt(CubeFace.POS_Y, height + past, height, 5), fromEast = leanAt(CubeFace.POS_X, height + past, height, 5);
			assertTrue(fromTop.distance(fromEast) < 1e-5, "the lean should be the same from either face, " + past + " past: " + fromTop + " and " + fromEast);
		}
	}

	/** Where three faces meet, the lean is between all three. */
	@Test
	void betweenThreeAtACorner() {
		double h = R + dev.outercraft.worldgen.PlanetTerrain.of(HOME).maxRise() + 3;
		Vector3d up = leanAt(CubeFace.POS_Y, h, h, h);
		assertEquals(up.x, up.y, 1e-6);
		assertEquals(up.y, up.z, 1e-6);
	}
}
