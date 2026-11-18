package dev.outercraft.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.longs.LongSet;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;

class ForeignViewsTest {
	private static final Universe UNIVERSE = Universe.forSeed(1);
	private static final BodySpec HOME = UNIVERSE.home();
	private static final int R = HOME.halfWidth();

	private static long chunkOf(FaceTransform t, int localX, int localZ) {
		return ForeignViews.pack(Math.floorDiv(t.originX() + localX, 16), Math.floorDiv(t.originZ() + localZ, 16));
	}

	@Test
	void middleOfAFaceSeesNoOtherFaces() {
		FaceTransform top = HOME.faceTransform(CubeFace.POS_Y);
		assertTrue(ForeignViews.compute(UNIVERSE, top.originX() + 0.5, 70, top.originZ() + 0.5, 6).isEmpty());
	}

	@Test
	void emptySpaceSeesNothing() {
		assertTrue(ForeignViews.compute(UNIVERSE, -500, 70, -500, 6).isEmpty());
	}

	@Test
	void nearAnEdgeTheNeighbouringFaceIsIncludedAndOnlyThatOne() {
		FaceTransform top = HOME.faceTransform(CubeFace.POS_Y);
		FaceTransform east = HOME.faceTransform(CubeFace.POS_X);
		// Ten blocks from the top face's +X edge.
		LongSet chunks = ForeignViews.compute(UNIVERSE, top.originX() + R - 10, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5, 6);
		assertFalse(chunks.isEmpty());

		// The east face's strip along the edge it shares with the top face (its local x = -R side).
		assertTrue(chunks.contains(chunkOf(east, -R + 5, 0)), "east face's near edge must be visible");
		assertFalse(chunks.contains(chunkOf(east, R - 5, 0)), "east face's far edge is out of range");

		for (long packed : chunks) {
			int blockX = (int) packed * 16;
			assertEquals(CubeFace.POS_X, PlotLayout.faceAt(blockX), "only the east face is near");
			assertEquals(HOME.index(), PlotLayout.bodyIndexAt(blockX, (int) (packed >> 32) * 16));
		}
	}

	@Test
	void aCornerSeesBothNeighbours() {
		FaceTransform top = HOME.faceTransform(CubeFace.POS_Y);
		LongSet chunks = ForeignViews.compute(UNIVERSE, top.originX() + R - 8, PlotLayout.SURFACE_Y + 2, top.originZ() + R - 8, 6);
		boolean east = false, south = false;

		for (long packed : chunks) {
			CubeFace face = PlotLayout.faceAt((int) packed * 16);
			east |= face == CubeFace.POS_X;
			south |= face == CubeFace.POS_Z;
		}

		assertTrue(east && south);
	}
}
