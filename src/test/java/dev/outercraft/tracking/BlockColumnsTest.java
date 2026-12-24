package dev.outercraft.tracking;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.function.LongPredicate;

import org.junit.jupiter.api.Test;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.Universe;

class BlockColumnsTest {
	private static final Universe UNIVERSE = Universe.forSeed(1);
	private static final int FAR = 1000;
	private static final LongPredicate NONE = chunk -> false;

	private static int chunkX(FaceTransform map, int localX) {
		return Math.floorDiv(map.originX() + localX, 16);
	}

	private static int chunkZ(FaceTransform map, int localZ) {
		return Math.floorDiv(map.originZ() + localZ, 16);
	}

	@Test
	void aFacesOwnChunksAndTheRingRoundThemAreAlwaysWorthHaving() {
		for (BodySpec body : UNIVERSE.bodies()) {
			if (!body.hasSurface()) {
				continue;
			}

			int r = body.halfWidth();

			for (CubeFace face : CubeFace.ALL) {
				FaceTransform map = body.faceTransform(face);

				for (int a = -r - 16; a < r + 16; a += 16) {
					for (int edge : new int[] {-r - 16, -r, r - 16, r}) {
						assertTrue(BlockColumns.always(UNIVERSE, chunkX(map, a), chunkZ(map, edge), FAR), body.name() + " " + face + " " + a + ", " + edge);
						assertTrue(BlockColumns.always(UNIVERSE, chunkX(map, edge), chunkZ(map, a), FAR), body.name() + " " + face + " " + edge + ", " + a);
					}

					// Past the ring, on every side, none.
					for (int out : new int[] {-r - 32, r + 16, r + 64}) {
						assertFalse(BlockColumns.always(UNIVERSE, chunkX(map, a), chunkZ(map, out), FAR), body.name() + " " + face + " " + a + ", " + out);
						assertFalse(BlockColumns.always(UNIVERSE, chunkX(map, out), chunkZ(map, a), FAR), body.name() + " " + face + " " + out + ", " + a);
					}
				}
			}
		}
	}

	@Test
	void pastTheRingWhatIsFoundToHoldBlocksAndWhatIsBesideIt() {
		FaceTransform map = UNIVERSE.home().faceTransform(CubeFace.POS_Y);
		int out = chunkX(map, UNIVERSE.home().halfWidth()) + 5, across = chunkZ(map, 0);
		LongSet built = new LongOpenHashSet();
		assertFalse(BlockColumns.wanted(UNIVERSE, out, across, FAR, built::contains));
		BlockColumns.addWithRing(out, across, built);

		for (int dx = -3; dx <= 3; dx++) {
			for (int dz = -3; dz <= 3; dz++) {
				// What has blocks has all its neighbors: drawing and lighting it wait for them.
				assertEquals(Math.max(Math.abs(dx), Math.abs(dz)) <= 1, BlockColumns.wanted(UNIVERSE, out + dx, across + dz, FAR, built::contains), dx + ", " + dz);
			}
		}
	}

	@Test
	void nearAPlayerEveryChunkIsThere() {
		FaceTransform map = UNIVERSE.home().faceTransform(CubeFace.POS_Y), space = UNIVERSE.home().spaceTransform();
		int out = chunkX(map, UNIVERSE.home().halfWidth()) + 9, across = chunkZ(map, 0);
		assertTrue(BlockColumns.wanted(UNIVERSE, out, across, BlockColumns.NEAR, NONE));
		assertFalse(BlockColumns.wanted(UNIVERSE, out, across, BlockColumns.NEAR + 1, NONE));
		assertTrue(BlockColumns.wanted(UNIVERSE, chunkX(space, 40), chunkZ(space, 40), BlockColumns.NEAR, NONE));
		assertFalse(BlockColumns.wanted(UNIVERSE, chunkX(space, 40), chunkZ(space, 40), BlockColumns.NEAR + 1, NONE), "empty space");
	}

	@Test
	void anOrbitingPlotsColumnsThatCanHaveBlocks() {
		OrbitingPlot plot = UNIVERSE.plots().getFirst();
		FaceTransform middle = plot.transform();
		int reach = plot.buildRadius();
		assertTrue(BlockColumns.always(UNIVERSE, chunkX(middle, 0), chunkZ(middle, 0), FAR));

		for (int a = -reach; a < reach; a += 16) {
			int b = (int) Math.sqrt((double) reach * reach - (double) a * a) - 1;
			assertTrue(BlockColumns.always(UNIVERSE, chunkX(middle, a), chunkZ(middle, b), FAR), a + ", " + b);
		}
	}
}
