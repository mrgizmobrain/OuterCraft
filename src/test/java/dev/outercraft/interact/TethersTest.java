package dev.outercraft.interact;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.round.FlatFaces;

/** Which way a lead over an edge pulls, and how far its ends are apart. */
class TethersTest {
	private static final int R = 192;

	/** From something so far before the edge between the top and the east, to who holds it so far past it, both on ground as high as the middle's. */
	private static Vector3d way(double fold, double before, double past) {
		Vector3d there = CubeFace.POS_X.bodyToLocal().apply(new Vector3d(R, R - past, 0), new Vector3d());
		Vector3d here = CubeFace.POS_Y.bodyToLocal().apply(new Vector3d(R - before, R, 0), new Vector3d());
		Vector3d way = Tethers.way(new FlatFaces(CubeFace.POS_X, fold), CubeFace.POS_Y, there, here);
		return CubeFace.POS_Y.localToBody().apply(way, new Vector3d());
	}

	@Test
	void onLevelGroundTheEndsAreAsFarApartAsTheGroundBetweenThem() {
		Vector3d way = way(R, 3, 4);
		assertEquals(7, way.x, 1e-6);
		assertEquals(0, way.y, 1e-6);
		assertEquals(20, way(R, 12, 8).length(), 1e-6);
	}

	@Test
	void byASeaItPullsTowardTheEdgeStill() {
		for (double before = 0.5; before < 10; before++) {
			for (double past = 0.5; past < 10; past++) {
				Vector3d way = way(R - 6, before, past);
				assertTrue(way.x > 0, "pulled away from the edge from " + before + " to " + past + ": " + way);
				assertTrue(way.length() <= Tethers.UNSEEN + 1e-6, "a lead there would break, from " + before + " to " + past + ": " + way);
			}
		}
	}

	@Test
	void whoIsSeenFarOffIsFarOff() {
		// (As drawn, twelve blocks less than by the maps.)
		assertEquals(28, way(R - 6, 20, 20).length(), 0.5);
	}
}
