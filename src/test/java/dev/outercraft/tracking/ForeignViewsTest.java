package dev.outercraft.tracking;

import java.util.EnumSet;
import java.util.Random;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import it.unimi.dsi.fastutil.longs.LongSet;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.PlanetTerrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
		// is about 94 blocks away, deep under the edges; a view of three chunks (the sections drawn reach 64
		// blocks every way) does not reach it.
		assertTrue(ForeignViews.compute(UNIVERSE, top.originX() + 0.5, 70, top.originZ() + 0.5, 3).isEmpty());
	}

	/** The home planet at the size worlds have by default, and what a player on its top face is sent of the others, seeing this many chunks. */
	private static final Universe LARGER = Universe.forSeed(1, WorldScale.DEFAULT, 1);

	/** (So high over the ground.) */
	private static LongSet sentFrom(int lx, double up, int lz, int view, int simulated) {
		FaceTransform top = LARGER.home().faceTransform(CubeFace.POS_Y);
		int ground = LARGER.home().halfWidth() + PlanetTerrain.of(LARGER.home()).groundOffset(CubeFace.POS_Y, lx, lz);
		return ForeignViews.compute(LARGER, top.originX() + lx + 0.5, top.originY() + ground + up, top.originZ() + lz + 0.5, 0, 0, 0, view, 16 * simulated, 0, chunk -> false);
	}

	private static int of(LongSet chunks, CubeFace face) {
		int n = 0;

		for (long packed : chunks) {
			n += LARGER.home().geometry().faceAt((int) packed * 16) == face ? 1 : 0;
		}

		return n;
	}

	@Test
	void theFacesRoundOneAreNotSentStraightThroughTheGround() {
		// (Until 2026-12-23 some 1100 chunks here, and with the longest view 2700: all of the four faces round it, though the edges hide them.)
		int near = sentFrom(0, 2, 0, 12, 12).size(), far = sentFrom(0, 2, 0, 32, 16).size();
		assertTrue(near < 400, "in the middle of a face, at the game's own settings, only the rows along the edges: " + near);
		assertTrue(far < 700, "with a long view, only what is as near by foot as the world goes on: " + far);
		// Deep down, where the faces meet, they are near.
		LongSet deep = sentFrom(0, -140, 0, 12, 12);

		for (CubeFace face : new CubeFace[] {CubeFace.POS_X, CubeFace.NEG_X, CubeFace.POS_Z, CubeFace.NEG_Z}) {
			assertTrue(of(deep, face) > 100, face + " deep down: " + of(deep, face));
		}
	}

	@Test
	void theNextFaceComesALittleAtATimeAndIsAllThereWellBeforeItsEdge() {
		int r = LARGER.home().halfWidth(), before = of(sentFrom(0, 2, 0, 32, 16), CubeFace.POS_X), most = 0;

		for (int in = r - 8; in >= ForeignViews.APPROACH; in -= 8) {
			int now = of(sentFrom(r - in, 2, 0, 32, 16), CubeFace.POS_X);
			most = Math.max(most, now - before);
			before = now;
		}

		assertTrue(most <= 120, "at most so many chunks more for every half chunk walked: " + most);
		LongSet near = sentFrom(r - ForeignViews.APPROACH, 2, 0, 32, 16);
		FaceTransform east = LARGER.home().faceTransform(CubeFace.POS_X);

		for (int lx = -r; lx < r; lx += 16) {
			for (int lz = -r; lz < r; lz += 16) {
				assertTrue(near.contains(chunkOf(east, lx, lz)), "all of the next face is there: " + lx + ", " + lz);
			}
		}
	}

	@Test
	void emptySpaceSeesNothing() {
		assertTrue(ForeignViews.compute(UNIVERSE, -500, 70, -500, 6).isEmpty());
	}

	@Test
	void comingUpToAClusterOfTheBeltLoadsTheSideOfItBeingComeUpTo() {
		BodySpec star = UNIVERSE.star();
		OrbitingPlot cluster = UNIVERSE.plots().get(0);
		double t = 5000;
		FaceTransform space = star.spaceTransform(), middle = cluster.transform();
		Vector3d where = cluster.offset(star, t, new Vector3d());

		// Coming in along -x, from well outside its reach: nothing yet.
		Vector3d far = space.bodyToPlot(new Vector3d(where).add(-(cluster.reach() + ForeignViews.PLOT_PRELOAD + 20), 0, 0), new Vector3d());
		assertTrue(ForeignViews.compute(UNIVERSE, far.x, far.y, far.z, 8, t).isEmpty());

		// Closer: chunks of the cluster's own plot, all on the side being come up to and all where it can have blocks.
		Vector3d near = space.bodyToPlot(new Vector3d(where).add(-(cluster.reach() + 40), 0, 0), new Vector3d());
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
		// (A view of three chunks: at more, the sections drawn reach the far end of the edge, and under seas
		// deep there, the faces either side.)
		LongSet chunks = ForeignViews.compute(UNIVERSE, top.originX() + R - 10, PlotLayout.SURFACE_Y + 2, top.originZ() + 0.5, 3);
		assertFalse(chunks.isEmpty());

		// The east face's strip along the edge it shares with the top face (its local x = -R side).
		assertTrue(chunks.contains(chunkOf(east, -R + 5, 0)), "east face's near edge must be visible");
		assertFalse(chunks.contains(chunkOf(east, R - 5, 0)), "east face's far edge is out of range");

		for (long packed : chunks) {
			int blockX = (int) packed * 16;
			assertEquals(CubeFace.POS_X, PlotLayout.Geometry.of(1).faceAt(blockX), "only the east face is near");
			assertEquals(HOME.index(), PlotLayout.Geometry.of(1).bodyIndexAt(blockX, (int) (packed >> 32) * 16));
		}
	}

	@Test
	void nearAnEdgeAtAShortViewEverySectionDrawnHasItsNeighborsCells() {
		FaceTransform top = HOME.faceTransform(CubeFace.POS_Y);
		FaceTransform east = HOME.faceTransform(CubeFace.POS_X);
		// Thirty blocks short of the edge, just over the ground, at the shortest view: the game draws the
		// sections three below the player's, holding the east face's cells down to 45 under the edge.
		LongSet chunks = ForeignViews.compute(UNIVERSE, top.originX() + R - 30 + 0.5, top.originY() + R + 3, top.originZ() + 0.5, 2);
		assertTrue(chunks.contains(chunkOf(east, -R + 45, 0)), "the east face 45 under the edge, in a section the game draws");
		assertFalse(chunks.contains(chunkOf(east, -R + 80, 0)), "the east face 80 under the edge is in none it draws");
	}

	@Test
	void howFarAColumnsOwnCellsAre() {
		Random random = new Random(3);

		for (int i = 0; i < 2000; i++) {
			double lx = random.nextInt(-300, 300) + 0.5, ly = random.nextInt(-200, 300) + 0.5, lz = random.nextInt(-300, 300) + 0.5;
			int cLx = 16 * random.nextInt(-14, 14), cLz = 16 * random.nextInt(-14, 14);
			double best = Double.MAX_VALUE;

			for (int x = cLx; x <= cLx + 16; x++) {
				for (int z = cLz; z <= cLz + 16; z++) {
					double y = Math.max(ly, Math.max(Math.abs(x), Math.abs(z)));
					best = Math.min(best, Math.sqrt((x - lx) * (x - lx) + (y - ly) * (y - ly) + (z - lz) * (z - lz)));
				}
			}

			double off = ForeignViews.nearestOwned(lx, ly, lz, cLx, cLz);
			assertTrue(off <= Math.max(0, best - 1) + 1e-9 && off >= best - 2, lx + ", " + ly + ", " + lz + " from the column at " + cLx + ", " + cLz + ": " + off + ", tried out " + best);
		}
	}

	/** Whether a spot of a body is seen from another: no ground or sea in between. */
	private static boolean isSeen(PlanetTerrain terrain, Vector3d eye, Vector3d spot) {
		Vector3d step = eye.sub(spot, new Vector3d()), at = new Vector3d(spot);
		int steps = (int) Math.ceil(step.length());
		step.div(steps);

		for (int i = 1; i < steps; i++) {
			at.add(step);
			int x = (int) Math.floor(at.x), y = (int) Math.floor(at.y), z = (int) Math.floor(at.z);

			if (terrain.isGround(x, y, z) || terrain.isWater(x, y, z)) {
				return false;
			}
		}

		return true;
	}

	@Test
	void whatIsSeenOverAnEdgeIsSent() {
		int seen = 0, missed = 0;

		for (int seed = 1; seed <= 6; seed++) {
			Universe universe = Universe.forSeed(seed, WorldScale.DEFAULT, 1);
			BodySpec home = universe.home();
			PlanetTerrain terrain = PlanetTerrain.of(home);
			FaceTransform top = home.faceTransform(CubeFace.POS_Y);
			int r = home.halfWidth(), farIn = r - ForeignViews.APPROACH;

			// From well in on a face, on the ground, on a tower and flying: too far in for the next face to be sent for its own sake.
			for (int[] at : new int[][] {{0, 2, 0}, {farIn - 10, 2, 0}, {-farIn + 20, 30, 40}, {30, 60, farIn - 25}, {-60, 150, -70}, {50, 150, -farIn + 5}}) {
				double x = top.originX() + at[0] + 0.5, y = top.originY() + r + terrain.groundOffset(CubeFace.POS_Y, at[0], at[2]) + at[1], z = top.originZ() + at[2] + 0.5;
				LongSet chunks = ForeignViews.compute(universe, x, y, z, 32);
				Vector3d eye = top.plotToBody(new Vector3d(x, y + 1.62, z), new Vector3d());

				for (CubeFace face : new CubeFace[] {CubeFace.POS_X, CubeFace.NEG_X, CubeFace.POS_Z, CubeFace.NEG_Z}) {
					FaceTransform map = home.faceTransform(face);

					for (int lx = -r + 4; lx < r; lx += 8) {
						for (int lz = -r + 4; lz < r; lz += 8) {
							// (The top of a tree there.)
							int offset = Math.max(terrain.groundOffset(face, lx, lz) + 10, PlanetTerrain.SEA_LEVEL_OFFSET);
							Vector3d spot = map.plotToBody(new Vector3d(map.originX() + lx + 0.5, map.originY() + r + offset + 0.5, map.originZ() + lz + 0.5), new Vector3d());

							if (isSeen(terrain, eye, spot)) {
								seen++;
								missed += chunks.contains(chunkOf(map, lx, lz)) ? 0 : 1;
							}
						}
					}
				}
			}
		}

		System.out.println(seen + " spots of other faces seen, " + missed + " of them not sent");
		assertTrue(seen > 500, "spots seen: " + seen);
		assertTrue(missed <= seen / 50, missed + " of " + seen + " spots seen are in chunks not sent");
	}

	@Test
	void aCornerSeesBothNeighbors() {
		FaceTransform top = HOME.faceTransform(CubeFace.POS_Y);
		LongSet chunks = ForeignViews.compute(UNIVERSE, top.originX() + R - 8, PlotLayout.SURFACE_Y + 2, top.originZ() + R - 8, 6);
		boolean east = false, south = false;

		for (long packed : chunks) {
			CubeFace face = PlotLayout.Geometry.of(1).faceAt((int) packed * 16);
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
			east |= PlotLayout.Geometry.of(1).faceAt((int) packed * 16) == CubeFace.POS_X;
		}

		assertTrue(east, "the east face is five blocks away, however far its own ground is");
	}

	@Test
	void nearTheCoreEveryOtherFaceIsIncluded() {
		FaceTransform top = HOME.faceTransform(CubeFace.POS_Y);
		LongSet chunks = ForeignViews.compute(UNIVERSE, top.originX() + 0.5, top.originY() + 20.5, top.originZ() + 0.5, 6);
		EnumSet<CubeFace> seen = EnumSet.noneOf(CubeFace.class);

		for (long packed : chunks) {
			seen.add(PlotLayout.Geometry.of(1).faceAt((int) packed * 16));
		}

		assertEquals(EnumSet.complementOf(EnumSet.of(CubeFace.POS_Y)), seen);
	}
}
