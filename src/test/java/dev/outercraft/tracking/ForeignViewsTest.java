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
		// Cradle is small enough at this size that, from the middle of a face, the other faces' ground
		// is about 94 blocks away, deep under the edges; a view of five chunks does not reach it.
		assertTrue(ForeignViews.compute(UNIVERSE, top.originX() + 0.5, 70, top.originZ() + 0.5, 5).isEmpty());
	}

	@Test
	void emptySpaceSeesNothing() {
		assertTrue(ForeignViews.compute(UNIVERSE, -500, 70, -500, 6).isEmpty());
	}

	@Test
	void comingUpToAClusterOfTheBeltLoadsTheSideOfItBeingComeUpTo() {
		BodySpec star = UNIVERSE.star();
		dev.outercraft.universe.OrbitingPlot cluster = UNIVERSE.plots().get(0);
		double t = 5000;
		FaceTransform space = star.spaceTransform(), middle = cluster.transform();
		org.joml.Vector3d where = cluster.offset(star, t, new org.joml.Vector3d());

		// Coming in along -x, from well outside its reach: nothing yet.
		org.joml.Vector3d far = space.bodyToPlot(new org.joml.Vector3d(where).add(-(cluster.reach() + ForeignViews.PLOT_PRELOAD + 20), 0, 0), new org.joml.Vector3d());
		assertTrue(ForeignViews.compute(UNIVERSE, far.x, far.y, far.z, 8, t).isEmpty());

		// Closer: chunks of the cluster's own plot, all on the side being come up to and all where it can have blocks.
		org.joml.Vector3d near = space.bodyToPlot(new org.joml.Vector3d(where).add(-(cluster.reach() + 40), 0, 0), new org.joml.Vector3d());
		LongSet chunks = ForeignViews.compute(UNIVERSE, near.x, near.y, near.z, 8, t);
		assertFalse(chunks.isEmpty());

		for (long packed : chunks) {
			int cx = (int) packed, cz = (int) (packed >> 32);
			double x = cx * 16 + 8 - middle.originX(), z = cz * 16 + 8 - middle.originZ();
			assertTrue(x < -cluster.reach() + 8 * 16 + 16, "on the near side: " + x);
			assertTrue(Math.sqrt(x * x + z * z) < cluster.buildRadius() + 16 + 12, "where there can be rock: " + x + ", " + z);
		}

		// Its middle is not among them: that comes in once inside, with the normal view.
		assertFalse(chunks.contains(ForeignViews.pack(Math.floorDiv(middle.originX(), 16), Math.floorDiv(middle.originZ(), 16))));
	}

	@Test
	void nearAnEdgeTheNeighboringFaceIsIncludedAndOnlyThatOne() {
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
	void aCornerSeesBothNeighbors() {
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

	@Test
	void deepDownNearAnEdgeTheNeighboringFaceIsStillIncluded() {
		FaceTransform top = HOME.faceTransform(CubeFace.POS_Y);
		// 150 blocks under the ground, five blocks from where the east face's pyramid begins.
		double ly = R - 150;
		LongSet chunks = ForeignViews.compute(UNIVERSE, top.originX() + ly - 5, top.originY() + ly, top.originZ() + 0.5, 6);
		boolean east = false;

		for (long packed : chunks) {
			east |= PlotLayout.faceAt((int) packed * 16) == CubeFace.POS_X;
		}

		assertTrue(east, "the east face is five blocks away, however far its own ground is");
	}

	@Test
	void nearTheCoreEveryOtherFaceIsIncluded() {
		FaceTransform top = HOME.faceTransform(CubeFace.POS_Y);
		LongSet chunks = ForeignViews.compute(UNIVERSE, top.originX() + 0.5, top.originY() + 20.5, top.originZ() + 0.5, 6);
		java.util.EnumSet<CubeFace> seen = java.util.EnumSet.noneOf(CubeFace.class);

		for (long packed : chunks) {
			seen.add(PlotLayout.faceAt((int) packed * 16));
		}

		assertEquals(java.util.EnumSet.complementOf(java.util.EnumSet.of(CubeFace.POS_Y)), seen);
	}
}
