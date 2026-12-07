package dev.outercraft.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/** Daylight mixing near edges: smooth, the same from either side, and each face's own away from edges. */
class FaceBlendTest {
	private static final BodySpec HOME = Universe.forSeed(42).home();

	private static FaceBlend.Weights at(CubeFace face, double x, double y, double z) {
		return FaceBlend.at(HOME, face, x, y, z, new FaceBlend.Weights());
	}

	@Test
	void middleOfAFaceIsItsOwn() {
		double h = HOME.halfWidth();
		FaceBlend.Weights mix = at(CubeFace.POS_Y, 0, h, 0);
		assertEquals(1, mix.count);
		assertEquals(1, mix.shareOf(CubeFace.POS_Y), 1e-12);
	}

	@Test
	void evenAtTheEdgeAndTheSameFromEitherSide() {
		double h = HOME.halfWidth();
		// On the edge between the top face and the east face, a third of the way along it.
		FaceBlend.Weights top = at(CubeFace.POS_Y, h, h, h / 3);
		FaceBlend.Weights east = at(CubeFace.POS_X, h, h, h / 3);
		assertEquals(0.5, top.shareOf(CubeFace.POS_Y), 1e-9);
		assertEquals(0.5, top.shareOf(CubeFace.POS_X), 1e-9);

		for (CubeFace face : CubeFace.ALL) {
			assertEquals(top.shareOf(face), east.shareOf(face), 1e-9, face.name());
		}
	}

	@Test
	void corner() {
		double h = HOME.halfWidth();
		FaceBlend.Weights mix = at(CubeFace.POS_Y, h, h, h);

		for (CubeFace face : new CubeFace[] {CubeFace.POS_X, CubeFace.POS_Y, CubeFace.POS_Z}) {
			assertEquals(1 / 3.0, mix.shareOf(face), 1e-9, face.name());
		}
	}

	@Test
	void smoothWalkingOverAnEdge() {
		double h = HOME.halfWidth();
		double last = 1;

		// Walking east over the top face's edge and down the east face, a block at a time.
		for (double d = -60; d <= 60; d += 1) {
			FaceBlend.Weights mix = d < 0 ? at(CubeFace.POS_Y, h + d, h, 0) : at(CubeFace.POS_X, h, h - d, 0);
			double share = mix.shareOf(CubeFace.POS_Y);
			assertTrue(Math.abs(share - last) < 0.06, "step at " + d + ": " + last + " to " + share);
			assertTrue(share <= last + 1e-12, "the top face's share only falls, at " + d);
			last = share;
		}

		assertEquals(0, last, 1e-12);
	}

	@Test
	void foldedFaceTakesTheCameraMixAtTheEdge() {
		double h = HOME.halfWidth();
		FaceBlend.Weights camera = at(CubeFace.POS_Y, h, h, 0);
		FaceBlend.Weights east = FaceBlend.folded(camera, CubeFace.POS_X, CubeFace.POS_Y, new FaceBlend.Weights());
		FaceBlend.Weights west = FaceBlend.folded(camera, CubeFace.NEG_X, CubeFace.POS_Y, new FaceBlend.Weights());

		for (CubeFace face : CubeFace.ALL) {
			assertEquals(camera.shareOf(face), east.shareOf(face), 1e-9, face.name());
		}

		// The far side of the body is its own.
		assertEquals(1, west.shareOf(CubeFace.NEG_X), 1e-9);

		// From the middle of the top face, the east face is lit by its own daylight alone.
		FaceBlend.Weights middle = at(CubeFace.POS_Y, 0, h, 0);
		assertEquals(1, FaceBlend.folded(middle, CubeFace.POS_X, CubeFace.POS_Y, new FaceBlend.Weights()).shareOf(CubeFace.POS_X), 1e-9);
	}
}
