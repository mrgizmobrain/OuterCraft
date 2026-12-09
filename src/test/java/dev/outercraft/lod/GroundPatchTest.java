package dev.outercraft.lod;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetTerrain;

class GroundPatchTest {
	private static final BodySpec HOME = Universe.forSeed(42).home();

	/** A torch on the real ground lights the far ground's cell it is in at night, at any cell size; the biome in the same number is kept apart. */
	@Test
	void lightsOnTheRealGroundLightTheirCells() {
		int[] summary = new int[RealGround.SIZE];
		int column = (5 + 16 * 9) * RealGround.PER_COLUMN;
		summary[column + 7] = 3 | 14 << 16;
		assertEquals(3, RealGround.biomeOf(summary[column + 7]));
		assertEquals(14, RealGround.glowOf(summary[column + 7]));
		// The chunk at (2, -1): blocks 32 to 47 across, -16 to -1 along.
		GroundPatch.Known known = pos -> pos == net.minecraft.world.level.ChunkPos.pack(2, -1) ? summary : null;
		Map<Long, Integer> chunks = new HashMap<>();
		assertEquals(14, GroundPatch.glowIn(known, 36, -8, 4, chunks), "the cell with the torch");
		assertEquals(0, GroundPatch.glowIn(known, 32, -8, 4, chunks), "the cell beside it");
		assertEquals(14, GroundPatch.glowIn(known, 32, -16, 16, chunks), "the whole chunk");
		assertEquals(14, GroundPatch.glowIn(known, 0, -32, 64, chunks), "a cell of many chunks");
		assertEquals(0, GroundPatch.glowIn(known, 64, -32, 32, chunks), "chunks with none");
	}

	@Test
	void theGridOfPatchesCoversEveryColumnThatCanHoldGround() {
		PlanetTerrain terrain = PlanetTerrain.of(HOME);
		int e = GroundPatch.extent(terrain), top = GroundPatch.topLevel(terrain);
		assertTrue(GroundPatch.size(top) >= 2 * e);
		assertTrue(GroundPatch.size(top - 1) < 2 * e);
		assertEquals(2 * GroundPatch.size(top - 1), GroundPatch.size(top));
	}

	/** At the finest level the columns' tops are exactly the world's own ground (or a sea's floor), in the body's coordinates (without a climate, so no trees). */
	@Test
	void finestPatchesStandOnTheRealGround() {
		PlanetTerrain terrain = PlanetTerrain.of(HOME);
		int e = GroundPatch.extent(terrain), r = HOME.halfWidth();
		// A patch near the middle of the top face, whose local axes are the body's own.
		int i = e / GroundPatch.CELLS, j = i;
		GroundPatch patch = GroundPatch.build(Universe.forSeed(42), terrain, null, null, null, CubeFace.POS_Y, 0, i, j, null);
		Map<Long, Float> tops = new HashMap<>();
		float[] p = patch.positions();

		for (int quad = 0; quad < patch.quadCount(); quad++) {
			int at = quad * 12;

			// Level quads (all four corners at one height) facing up: tops.
			if (p[at + 1] == p[at + 4] && p[at + 1] == p[at + 7] && p[at + 1] == p[at + 10] && p[at + 5] > p[at + 2]) {
				int x = (int) Math.floor(Math.min(p[at], p[at + 6])), z = (int) Math.floor(Math.min(p[at + 2], p[at + 8]));
				tops.put((long) x << 32 | (z & 0xFFFFFFFFL), p[at + 1]);
			}
		}

		int x0 = -e + i * GroundPatch.CELLS, z0 = -e + j * GroundPatch.CELLS;

		for (int a = 0; a < GroundPatch.CELLS; a += 3) {
			for (int b = 0; b < GroundPatch.CELLS; b += 3) {
				int x = x0 + a, z = z0 + b;
				int ground = terrain.groundOffset(CubeFace.POS_Y, x, z);
				// A sea's column stands to its floor (its water is drawn over it apart).
				float expected = r + ground;
				Float top = tops.get((long) x << 32 | (z & 0xFFFFFFFFL));
				assertEquals(expected, top, 1e-4f, "top of column " + x + ", " + z);
			}
		}
	}

	@Test
	void sidesShowWhatTheNeighborDoesNotCover() {
		int deep = 0;
		// A neighbor two lower: the top two cells' side shows.
		assertArrayEquals(new int[] {68, 70}, GroundPatch.exposed(10, 70, GroundPatch.covers(68, 10, 0, 0, 0, deep)));
		// A neighbor as high or higher: nothing.
		assertArrayEquals(new int[0], GroundPatch.exposed(10, 70, GroundPatch.covers(72, 10, 0, 0, 0, deep)));
		// In another patch, which may be drawn coarser: a skirt below the neighbor's top.
		assertArrayEquals(new int[] {66, 70}, GroundPatch.exposed(10, 70, GroundPatch.covers(72, 10, 0, 0, 6, deep)));
		// No ground next to it: the whole column (down to where it is never seen).
		assertArrayEquals(new int[] {40, 70}, GroundPatch.exposed(40, 70, GroundPatch.covers(PlanetTerrain.NO_GROUND, 0, 0, 0, 0, 40)));
		// Near an edge, the neighbor holds no cells below 60 (another face's, maybe air): the side shows there too.
		assertArrayEquals(new int[] {50, 60, 68, 70}, GroundPatch.exposed(50, 70, GroundPatch.covers(68, 60, 0, 0, 0, 40)));
		// A crown beside a crown: only what sticks out over or under the neighbor's.
		assertArrayEquals(new int[] {74, 75, 78, 80}, GroundPatch.exposed(74, 80, GroundPatch.covers(70, 10, 75, 78, 0, deep)));
	}

	/** Forests have trees standing on the ground, plains hardly any, deserts none; the same every time. */
	@Test
	void treesGrowWhereTheBiomeGrowsThem() {
		int forest = 0, plains = 0;

		for (int x = 0; x < 64; x++) {
			for (int z = 0; z < 64; z++) {
				forest += FarTrees.crownAt(7, CubeFace.POS_Y, x, z, dev.outercraft.worldgen.PlanetBiome.FOREST) != null ? 1 : 0;
				plains += FarTrees.crownAt(7, CubeFace.POS_Y, x, z, dev.outercraft.worldgen.PlanetBiome.PLAINS) != null ? 1 : 0;
				assertEquals(null, FarTrees.crownAt(7, CubeFace.POS_Y, x, z, dev.outercraft.worldgen.PlanetBiome.DESERT));
			}
		}

		assertTrue(forest > 64 * 64 / 3, "crowns should cover much of a forest: " + forest);
		assertTrue(plains < 64 * 64 / 10, "crowns should cover little of the plains: " + plains);
		assertEquals(FarTrees.crownAt(7, CubeFace.POS_Y, 5, 9, dev.outercraft.worldgen.PlanetBiome.FOREST), FarTrees.crownAt(7, CubeFace.POS_Y, 5, 9, dev.outercraft.worldgen.PlanetBiome.FOREST));
	}

	/** Under water, a sea's floor is lit as the game lights it there: one sky light less a block of water over it. */
	@Test
	void deepFloorsAreDark() {
		assertEquals(15, GroundPatch.under(0));
		assertEquals(10, GroundPatch.under(5));
		assertEquals(0, GroundPatch.under(60));
	}
}
