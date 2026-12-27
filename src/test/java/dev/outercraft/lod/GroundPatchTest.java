package dev.outercraft.lod;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.GiantClouds;
import dev.outercraft.worldgen.GroundTops;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroundPatchTest {
	private static final BodySpec HOME = Universe.forSeed(42).home();

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	/** Gives each block its own number for a texture, so that a quad tells which one it shows; in a world with frost all over, or none (or seas frozen over in strips this wide). */
	private record Numbers(boolean frost, int strips) implements GroundPatch.Palette {
		Numbers(boolean frost) {
			this(frost, 0);
		}

		@Override
		public int top(BlockState state, PlanetBiome biome) {
			return 0xFF808080;
		}

		@Override
		public int side(BlockState state, PlanetBiome biome) {
			return 0xFF808080;
		}

		@Override
		public int sprite(BlockState state, boolean top) {
			return Block.getId(state);
		}

		/** (No model for torches.) */
		@Override
		public int plant(BlockState state) {
			return state.is(Blocks.TORCH) ? -1 : Block.getId(state);
		}

		@Override
		public boolean freezes(PlanetBiome biome, int realBiome, int x, int y, int z) {
			return strips == 0 ? frost : Math.floorMod(x, 2 * strips) < strips;
		}

		@Override
		public boolean snows(PlanetBiome biome, int realBiome, int x, int y, int z) {
			return frost;
		}
	}

	/** A torch on the real ground lights the far ground's cell it is in at night, at any cell size; the biome in the same number is kept apart. */
	@Test
	void lightsOnTheRealGroundLightTheirCells() {
		int[] summary = new int[RealGround.SIZE];
		int column = (5 + 16 * 9) * RealGround.PER_COLUMN;
		summary[column + 7] = 3 | 14 << 16 | 12 << 12;
		assertEquals(3, RealGround.biomeOf(summary[column + 7]));
		assertEquals(14, RealGround.glowOf(summary[column + 7]));
		assertEquals(12, RealGround.hungGlowOf(summary[column + 7]));
		assertTrue(PlanetBiome.values().length < 0xFFF);
		// The chunk at (2, -1): blocks 32 to 47 across, -16 to -1 along.
		GroundPatch.Known known = pos -> pos == ChunkPos.pack(2, -1) ? summary : null;
		Map<Long, Integer> chunks = new HashMap<>();
		assertEquals(14, GroundPatch.glowIn(known, 36, -8, 4, false, chunks), "the cell with the torch");
		assertEquals(12, GroundPatch.glowIn(known, 36, -8, 4, true, chunks), "and the lamp on the bridge over it");
		assertEquals(0, GroundPatch.glowIn(known, 32, -8, 4, false, chunks), "the cell beside it");
		assertEquals(14, GroundPatch.glowIn(known, 32, -16, 16, false, chunks), "the whole chunk");
		assertEquals(14, GroundPatch.glowIn(known, 0, -32, 64, false, chunks), "a cell of many chunks");
		assertEquals(0, GroundPatch.glowIn(known, 64, -32, 32, false, chunks), "chunks with none");
	}

	@Test
	void theGridOfPatchesCoversEveryColumnThatCanHoldGround() {
		PlanetTerrain terrain = PlanetTerrain.of(HOME);
		int e = GroundPatch.extent(terrain), top = GroundPatch.topLevel(terrain);
		assertTrue(GroundPatch.size(top) >= 2 * e);
		assertTrue(GroundPatch.size(top - 1) < 2 * e);
		assertEquals(2 * GroundPatch.size(top - 1), GroundPatch.size(top));

		// And lies as the map's chunks do, on every face.
		for (BodySpec body : Universe.forSeed(42).bodies()) {
			for (CubeFace face : CubeFace.ALL) {
				assertEquals(0, Math.floorMod(body.faceTransform(face).originX() - GroundPatch.extent(PlanetTerrain.of(body)), 16), body.name() + " " + face);
				assertEquals(0, Math.floorMod(body.faceTransform(face).originZ() - GroundPatch.extent(PlanetTerrain.of(body)), 16), body.name() + " " + face);
			}
		}
	}

	/** Along every chunk's border there are walls in the ground, wholly under it on both sides, so that a cave open toward it (in a real chunk beside it) ends there. */
	@Test
	void wallsStandInTheGroundAlongChunks() {
		PlanetTerrain terrain = PlanetTerrain.of(HOME);
		int e = GroundPatch.extent(terrain), deep = HOME.halfWidth() - terrain.maxDepth() - 2;

		for (int level = 0; level <= 2; level++) {
			int size = GroundPatch.size(level), c = 1 << level, middle = e / size, across = 0;
			int originX = HOME.faceTransform(CubeFace.POS_Y).originX(), originZ = HOME.faceTransform(CubeFace.POS_Y).originZ();
			GroundPatch patch = GroundPatch.build(Universe.forSeed(42), terrain, null, null, null, CubeFace.POS_Y, level, middle, middle, null);
			float[] tops = new float[GroundPatch.CELLS * GroundPatch.CELLS];
			GroundPatch.Quads quads = patch.ground();

			for (int quad = 0; quad < quads.count(); quad++) {
				if (quads.ways()[quad] == GroundPatch.UP) {
					tops[quads.cells()[quad]] = quads.places()[quad * GroundPatch.Quads.PLACE + 1];
				}
			}

			for (int quad = 0; quad < quads.count(); quad++) {
				if (quads.sprites()[quad] != GroundPatch.WALL) {
					continue;
				}

				float[] p = Arrays.copyOfRange(quads.places(), quad * GroundPatch.Quads.PLACE, (quad + 1) * GroundPatch.Quads.PLACE);
				int way = quads.ways()[quad], a = quads.cells()[quad] / GroundPatch.CELLS, b = quads.cells()[quad] % GroundPatch.CELLS;
				boolean alongZ = way == GroundPatch.EAST || way == GroundPatch.WEST;
				int out = way == GroundPatch.EAST || way == GroundPatch.SOUTH ? 1 : -1;
				assertEquals(0, Math.floorMod(alongZ ? originX + (int) p[0] : originZ + (int) p[2], 16), "on a chunk's border");
				assertTrue(p[1] >= deep && p[4] > 0);

				for (int k = 0; k < p[3] / c; k++) {
					int own = alongZ ? a * GroundPatch.CELLS + b + k : (a + k) * GroundPatch.CELLS + b, na = alongZ ? a + out : a + k, nb = alongZ ? b + k : b + out;
					assertTrue(p[1] + p[4] <= tops[own], "under its own ground, level " + level);

					if (na >= 0 && nb >= 0 && na < GroundPatch.CELLS && nb < GroundPatch.CELLS) {
						assertTrue(p[1] + p[4] <= tops[na * GroundPatch.CELLS + nb], "and its neighbor's, level " + level);
					}
				}

				across += (int) p[3];
			}

			// Both ways of both of the lines each chunk has.
			assertEquals(level > 1 ? 0 : 4 * (size / 16) * size, across, "blocks of walls, level " + level);
		}
	}

	/**
	 * A sea of lava lies as low in its blocks as the game draws it. Its walls end, and its shores begin, under that: where the real chunks' lava ended, they stood out of
	 * it in dark dashes (until 2026-12-24).
	 */
	@Test
	void lavaLiesAsLowAsTheGamesOwn() {
		Universe universe = Universe.forSeed(1);
		lavaLiesLow(universe, universe.bodies().stream().filter(BodySpec::isStar).findFirst().orElseThrow());
		BodySpec hot = null;

		for (long seed = 1; hot == null; seed++) {
			universe = Universe.forSeed(seed);
			hot = universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.PLANET && b.hasGround() && !PlanetTerrain.of(b).isGiant() && PlanetTerrain.of(b).hasSeas()
					&& PlanetTerrain.of(b).seasAreLava()).findFirst().orElse(null);
		}

		lavaLiesLow(universe, hot);
	}

	private static void lavaLiesLow(Universe universe, BodySpec hot) {
		PlanetTerrain terrain = PlanetTerrain.of(hot);
		// (A star's sea has no floor: its ground there is said to be right at the sea's top.)
		int dry = hot.isStar() ? PlanetTerrain.SEA_LEVEL_OFFSET + 1 : PlanetTerrain.SEA_LEVEL_OFFSET;
		int e = GroundPatch.extent(terrain), r = hot.halfWidth(), sea = r + PlanetTerrain.SEA_LEVEL_OFFSET, size = GroundPatch.size(0), lava = 0, walls = 0, shores = 0;

		for (int patch = 0; patch < 64; patch++) {
			int i = (e - r / 2) / size + 1 + patch / 8 * r / size / 9, j = (e - r / 2) / size + 1 + patch % 8 * r / size / 9;
			GroundPatch.Quads quads = GroundPatch.build(universe, terrain, null, null, null, CubeFace.POS_Y, 0, i, j, null).ground();
			boolean[] molten = new boolean[GroundPatch.CELLS * GroundPatch.CELLS], land = new boolean[molten.length], shore = new boolean[molten.length];

			for (int quad = 0; quad < quads.count(); quad++) {
				if (quads.ways()[quad] == GroundPatch.UP) {
					int cell = quads.cells()[quad], lx = i * size - e + cell / GroundPatch.CELLS, lz = j * size - e + cell % GroundPatch.CELLS;
					float y = quads.places()[quad * GroundPatch.Quads.PLACE + 1];
					molten[cell] = y != Math.round(y);
					land[cell] = !molten[cell] && y >= sea;
					assertEquals(terrain.groundOffset(CubeFace.POS_Y, lx, lz) < dry, molten[cell] && y < sea, hot.name() + "'s lava at " + lx + ", " + lz);
					assertTrue(!molten[cell] || Math.abs(Math.ceil(y) - y - 1 / 9.0) < 1e-3, "a ninth of a block down");
					lava += molten[cell] ? 1 : 0;
				}
			}

			for (int quad = 0; quad < quads.count(); quad++) {
				float[] p = Arrays.copyOfRange(quads.places(), quad * GroundPatch.Quads.PLACE, (quad + 1) * GroundPatch.Quads.PLACE);
				int cell = quads.cells()[quad];

				if (quads.sprites()[quad] == GroundPatch.WALL && molten[cell]) {
					assertTrue(p[1] + p[4] <= sea - 1 || p[1] + p[4] > sea, "a wall in a sea of lava ends at " + (p[1] + p[4] - sea));
					walls++;
				}

				if (quads.ways()[quad] == GroundPatch.EAST && land[cell] && p[1] <= sea - 1) {
					shore[cell] = true;
				}
			}

			for (int cell = 0; cell < molten.length - GroundPatch.CELLS; cell++) {
				if (land[cell] && molten[cell + GroundPatch.CELLS]) {
					assertTrue(shore[cell], "a shore beside lava begins under its surface");
					shores++;
				}
			}
		}

		assertTrue(lava > 1000 && walls > 10 && shores > 10, hot.name() + ": " + lava + " columns of lava, " + walls + " walls in them, " + shores + " shores");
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
		float[] p = patch.ground().places();

		for (int quad = 0; quad < patch.ground().count(); quad++) {
			int at = quad * GroundPatch.Quads.PLACE;

			if (patch.ground().ways()[quad] == GroundPatch.UP) {
				tops.put((long) (int) p[at] << 32 | ((int) p[at + 2] & 0xFFFFFFFFL), p[at + 1]);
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

	/** A rock floating over the real ground hangs there, with the ground under it, in columns of any width: no pillar down to it. The lamps on it light it, not the ground. */
	@Test
	void thingsHoverOverTheGround() {
		int stone = Block.getId(Blocks.STONE.defaultBlockState()), sand = Block.getId(Blocks.SAND.defaultBlockState()), water = Block.getId(Blocks.WATER.defaultBlockState());
		int[] summary = new int[RealGround.SIZE];

		for (int column = 0; column < 256; column++) {
			boolean over = (column & 15) >= 4 && (column & 15) < 12 && column >> 4 >= 4 && column >> 4 < 12;
			// (Over a sea, one block deep.)
			int[] numbers = {4, water, over ? 20 : 0, over ? 25 : 0, over ? sand | RealGround.HOVERING : 0, 3, sand, PlanetBiome.OCEAN.ordinal() + 1 | (over ? 9 << 12 : 0), over ? RealGround.hung(stone, 2) : 0};
			System.arraycopy(numbers, 0, summary, column * RealGround.PER_COLUMN, numbers.length);
		}

		Universe universe = Universe.forSeed(42);
		PlanetTerrain terrain = PlanetTerrain.of(HOME);
		int r = HOME.halfWidth();

		for (int level = 0; level <= 2; level++) {
			int middle = GroundPatch.extent(terrain) / GroundPatch.size(level), c = 1 << level;
			GroundPatch patch = GroundPatch.build(universe, terrain, PlanetClimate.of(universe, HOME), new Numbers(false), pos -> summary, CubeFace.POS_Y, level, middle, middle, null);
			Map<Integer, Integer> ups = new HashMap<>(), downs = new HashMap<>();
			int sides = 0;

			for (int quad = 0; quad < patch.ground().count(); quad++) {
				float[] p = Arrays.copyOfRange(patch.ground().places(), quad * GroundPatch.Quads.PLACE, (quad + 1) * GroundPatch.Quads.PLACE);
				int way = patch.ground().ways()[quad], sprite = patch.ground().sprites()[quad], y = Math.round(p[1]) - r;
				assertEquals(y >= 20 ? 9 : 0, patch.ground().light()[quad] >> 4 & 15, "the light given off at " + y + ", level " + level);

				if (way == GroundPatch.UP) {
					ups.merge(y, 1, Integer::sum);
					assertTrue(y != 25 || sprite == sand, "the rock's top is sand");
				} else if (way == GroundPatch.DOWN) {
					downs.merge(y, 1, Integer::sum);
				} else if (y >= 4) {
					// (Its top two blocks are sand at the sides too.)
					sides += y == 20 ? 1 : 0;
					assertTrue(y == 20 && p[4] == 3 || y == 23 && p[4] == 2, "nothing hangs from the rock down to the sea, at level " + level + ": from " + y + ", " + p[4] + " high");
					assertEquals(y == 20 ? stone : sand, sprite, "the rock's sides are stone, and its upper ones sand");
				}
			}

			// (Wide columns only half under it have it too: theirs are not the chunk's own blocks' edges.)
			int all = GroundPatch.CELLS * GroundPatch.CELLS, rock = all / 4, around = 4 * (8 / c) * (all * c * c / 256);
			assertEquals(ups.get(25), downs.get(20), "as many undersides as tops, level " + level);
			assertTrue(ups.get(25) >= rock && ups.get(25) <= (level == 0 ? rock : 2 * rock), "the rock's tops, level " + level + ": " + ups.get(25) + " for " + rock);
			assertEquals(all, ups.get(3), "the sea's floor under it and all round");
			assertTrue(sides >= around && sides <= (level == 0 ? around : 2 * around), "and its sides: " + sides + " for " + around);
		}
	}

	/**
	 * What hovers shows blocks at its sides, never air: one told of before the server looked for a block there (a tower whose roof reaches out over
	 * nothing) shows its top's, until it is told of anew. (Air has no texture: until 2026-12-25 such sides were drawn in black and magenta.)
	 */
	@Test
	void whatHoversNeverShowsAirAtItsSides() {
		int planks = Block.getId(Blocks.SPRUCE_PLANKS.defaultBlockState()), stone = Block.getId(Blocks.STONE.defaultBlockState()), plains = PlanetBiome.PLAINS.ordinal() + 1;
		int[] summary = new int[RealGround.SIZE], told = new int[RealGround.SIZE];

		for (int column = 0; column < 256; column++) {
			int x = column & 15, z = column >> 4;
			boolean over = x >= 4 && x < 12 && z >= 4 && z < 12;
			put(summary, x, z, 6, stone, over ? 20 : 0, over ? 24 : 0, over ? planks | RealGround.HOVERING : 0, stone, stone, plains, over ? RealGround.hung(0, 1) : 0, 0);
			put(told, x, z, 6, stone, over ? 20 : 0, over ? 24 : 0, over ? planks | RealGround.HOVERING : 0, stone, stone, plains, over ? RealGround.hung(planks, 1) : 0, 0);
		}

		assertTrue(RealGround.isOld(summary, false), "it is summed up anew when it can be");
		assertTrue(!RealGround.isOld(told, false));
		Universe universe = Universe.forSeed(42);
		PlanetTerrain terrain = PlanetTerrain.of(HOME);

		for (int level = 0; level <= 2; level++) {
			int middle = GroundPatch.extent(terrain) / GroundPatch.size(level), sides = 0;
			GroundPatch patch = GroundPatch.build(universe, terrain, PlanetClimate.of(universe, HOME), new Numbers(false), pos -> summary, CubeFace.POS_Y, level, middle, middle, null);

			for (int quad = 0; quad < patch.ground().count(); quad++) {
				int sprite = patch.ground().sprites()[quad];
				assertTrue(sprite < 0 || !Block.stateById(sprite).isAir(), "a quad showing air, level " + level);
				sides += patch.ground().ways()[quad] >= GroundPatch.EAST && sprite == planks ? 1 : 0;
			}

			assertTrue(sides > 0, "its sides show its planks, level " + level);
		}
	}

	/** A star's ground as guessed is what it is made of: a sea of lava with outcrops of netherrack. (Until 2026-12-25 it was in plain colors, gray beside the real ground.) */
	@Test
	void aStarsGroundIsLavaAndNetherrack() {
		Universe universe = Universe.forSeed(42);
		BodySpec star = universe.bodies().stream().filter(BodySpec::isStar).findFirst().orElseThrow();
		PlanetTerrain terrain = PlanetTerrain.of(star);
		int lava = Block.getId(Blocks.LAVA.defaultBlockState()), netherrack = Block.getId(Blocks.NETHERRACK.defaultBlockState());
		Map<Integer, Integer> shown = new HashMap<>();

		for (int level = 0; level <= 2; level++) {
			for (int i = 1; i < 2 * GroundPatch.extent(terrain) / GroundPatch.size(level) - 1; i += 2) {
				GroundPatch patch = GroundPatch.build(universe, terrain, null, new Numbers(false), null, CubeFace.POS_Y, level, i, i, null);

				for (int quad = 0; quad < patch.ground().count(); quad++) {
					if (patch.ground().ways()[quad] == GroundPatch.UP) {
						shown.merge(patch.ground().sprites()[quad], 1, Integer::sum);
					}
				}
			}
		}

		assertEquals(Set.of(lava, netherrack), shown.keySet());
		assertTrue(shown.get(lava) > shown.get(netherrack), "mostly sea: " + shown);
	}

	/**
	 * What stands on the ground is drawn there block by block, each block of a wider column with its own, as high as it is: grass, a fern of two halves,
	 * sugar cane; not what the palette has no model of, nothing in patches too coarse for it, and nothing where it is not asked for.
	 */
	@Test
	void plantsStandOnTheGround() {
		int grass = Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), dirt = Block.getId(Blocks.DIRT.defaultBlockState()), plains = PlanetBiome.PLAINS.ordinal() + 1;
		BlockState fern = Blocks.LARGE_FERN.defaultBlockState(), upper = fern.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
		int blade = Block.getId(Blocks.SHORT_GRASS.defaultBlockState()), cane = Block.getId(Blocks.SUGAR_CANE.defaultBlockState());
		int[] summary = new int[RealGround.SIZE];

		for (int column = 0; column < 256; column++) {
			int x = column & 15, z = column >> 4;
			int stands = z % 4 != 0 ? 0 : switch (x % 4) {
				case 0 -> RealGround.standing(Blocks.SHORT_GRASS.defaultBlockState(), 1);
				case 1 -> RealGround.standing(fern, 2);
				case 2 -> RealGround.standing(Blocks.SUGAR_CANE.defaultBlockState(), 3);
				default -> RealGround.standing(Blocks.TORCH.defaultBlockState(), 1);
			};
			put(summary, x, z, 10, grass, 0, 0, 0, dirt, grass, plains, 0, stands);
		}

		Universe universe = Universe.forSeed(42);
		PlanetTerrain terrain = PlanetTerrain.of(HOME);
		PlanetClimate climate = PlanetClimate.of(universe, HOME);
		int r = HOME.halfWidth();

		for (int level = 0; level <= 2; level++) {
			int c = 1 << level, middle = GroundPatch.extent(terrain) / GroundPatch.size(level), fours = GroundPatch.size(level) * GroundPatch.size(level) / 16;
			GroundPatch.Quads bare = GroundPatch.build(universe, terrain, climate, new Numbers(false), pos -> summary, CubeFace.POS_Y, level, middle, middle, null).plants();
			GroundPatch.Quads plants = GroundPatch.build(universe, terrain, climate, new Numbers(false), pos -> summary, CubeFace.POS_Y, level, middle, middle, null, true).plants();
			assertEquals(0, bare.count(), "none unless asked for, level " + level);
			assertEquals(c <= 2 ? 6 * fours : 0, plants.count(), "one for each block of each, level " + level);

			for (int quad = 0; quad < plants.count(); quad++) {
				float[] p = Arrays.copyOfRange(plants.places(), quad * GroundPatch.Quads.PLACE, (quad + 1) * GroundPatch.Quads.PLACE);
				int x = Math.floorMod((int) p[0], 4), up = Math.round(p[1]) - r - 10;
				assertEquals(GroundPatch.PLANT, plants.ways()[quad]);
				assertEquals(0, Math.floorMod((int) p[2], 4), "in its own row");
				assertTrue(up >= 0 && up <= x, "as high as it is: " + up + " up at " + x);
				assertEquals(x == 0 ? blade : x == 1 ? Block.getId(up == 0 ? fern : upper) : cane, plants.sprites()[quad], "what stands at " + x + ", " + up + " up");
			}
		}
	}

	/** One column of a chunk's summary: the numbers as {@link RealGround} has them. */
	private static void put(int[] summary, int x, int z, int... numbers) {
		System.arraycopy(numbers, 0, summary, (x + 16 * z) * RealGround.PER_COLUMN, numbers.length);
	}

	/**
	 * A tree by a face's edge leans out over it whole, as the server has told of it: its leaves over columns with no ground of the face's
	 * (the cells below are the neighboring face's) and its trunk on a hill that reaches out over it. Where the server has told of nothing there is
	 * nothing, and a sea's shared cells are left to the neighbor. (Until 2026-12-24 trees at an edge were cut off along it.)
	 */
	@Test
	void treesLeanOutOverAnEdge() {
		int grass = Block.getId(Blocks.GRASS_BLOCK.defaultBlockState()), dirt = Block.getId(Blocks.DIRT.defaultBlockState()), leaves = Block.getId(Blocks.OAK_LEAVES.defaultBlockState()),
				log = Block.getId(Blocks.OAK_LOG.defaultBlockState()), water = Block.getId(Blocks.WATER.defaultBlockState()), plains = PlanetBiome.PLAINS.ordinal() + 1;
		int[] summary = new int[RealGround.SIZE];

		// The first chunk past the edge: a hill ten high for two blocks, a trunk on its second, leaves for six; then nothing, then the sea.
		for (int z = 0; z < 16; z++) {
			for (int x = 0; x < 16; x++) {
				if (x < 2) {
					put(summary, x, z, 10, grass, 14, 18, leaves, dirt, dirt, plains, x == 1 ? log : 0);
				} else if (x < 6) {
					put(summary, x, z, 0, 0, 14, 18, leaves, 0, 0, 0, 0);
				} else if (x >= 10) {
					put(summary, x, z, PlanetTerrain.SEA_LEVEL_OFFSET, water, 0, 0, 0, -8, dirt, plains, 0);
				}
			}
		}

		Universe universe = Universe.forSeed(42);
		PlanetTerrain terrain = PlanetTerrain.of(HOME);
		int r = HOME.halfWidth(), e = GroundPatch.extent(terrain);
		FaceTransform map = HOME.faceTransform(CubeFace.POS_Y);
		long chunk = ChunkPos.pack(map.originX() + r >> 4, map.originZ() >> 4);
		assertEquals(0, map.originX() + r & 15, "the edge is where a chunk ends");

		for (int level = 0; level <= 1; level++) {
			int c = 1 << level, size = GroundPatch.size(level), i = (e + r) / size, j = e / size;
			GroundPatch patch = GroundPatch.build(universe, terrain, PlanetClimate.of(universe, HOME), new Numbers(false), pos -> pos == chunk ? summary : null, CubeFace.POS_Y, level, i, j, null);
			int tops = 0, undersides = 0, ends = 0, trunks = 0;

			for (int quad = 0; quad < patch.ground().count(); quad++) {
				float[] p = Arrays.copyOfRange(patch.ground().places(), quad * GroundPatch.Quads.PLACE, (quad + 1) * GroundPatch.Quads.PLACE);
				int way = patch.ground().ways()[quad], sprite = patch.ground().sprites()[quad], cell = patch.ground().cells()[quad];
				int lx = -e + i * size + cell / GroundPatch.CELLS * c, lz = -e + j * size + cell % GroundPatch.CELLS * c;

				if (lx < r || lz < 0 || lz >= 16) {
					continue;
				}

				assertTrue(lx < r + 6, "nothing where the server told of nothing: a quad at " + (lx - r) + " past the edge, " + (p[1] - r) + " up, showing " + Block.stateById(sprite));
				tops += way == GroundPatch.UP && p[1] == r + 18 && sprite == leaves ? 1 : 0;
				undersides += way == GroundPatch.DOWN && p[1] == r + 14 && sprite == leaves ? 1 : 0;
				ends += way == GroundPatch.EAST && p[0] == r + 6 && p[1] == r + 14 && p[4] == 4 && sprite == leaves ? 1 : 0;
				trunks += way >= GroundPatch.EAST && sprite == log && p[1] == r + 10 && p[4] == 4 ? 1 : 0;
			}

			assertEquals(6 * 16 / (c * c), tops, "the crown's top, level " + level);
			assertEquals((level == 0 ? 5 * 16 : 3 * 8), undersides, "its underside, but for right over the trunk, level " + level);
			assertEquals(16 / c, ends, "and its side out past the edge, level " + level);
			assertTrue(trunks >= 16 / c, "and the trunk on the hill, level " + level + ": " + trunks);

			for (int quad = 0; quad < patch.water().count(); quad++) {
				assertTrue(patch.water().places()[quad * GroundPatch.Quads.PLACE] <= r, "the sea past the edge is the neighbor's");
			}
		}
	}

	/** A gas giant's ground is its deck of cloud, as the server has told of it: with its gaps, and nothing under it but its sea of lava, far down. One told of with no deck (as they were before 2026-12-24, with an island far below for ground) is the seed's. */
	@Test
	void giantsHaveTheirDecksForGround() {
		Universe universe = Universe.forSeed(1);
		BodySpec giant = universe.bodies().stream().filter(body -> PlanetTerrain.of(body).isGiant()).findFirst().orElseThrow();
		PlanetTerrain terrain = PlanetTerrain.of(giant);
		int r = giant.halfWidth(), cloud = Block.getId(Blocks.POWDER_SNOW.defaultBlockState()), base = GiantClouds.of(giant).deckBase(), sea = GiantClouds.of(giant).seaTop();
		int[] summary = new int[RealGround.SIZE], old = new int[RealGround.SIZE];

		for (int z = 0; z < 16; z++) {
			for (int x = 0; x < 16; x++) {
				put(old, x, z, -60, Block.getId(Blocks.AMETHYST_BLOCK.defaultBlockState()), 0, 0, 0, 0, 0, 1, 0);

				if (x < 8) {
					put(summary, x, z, 6, cloud, 0, 0, 0, cloud, cloud, 1, 0);
				}
			}
		}

		for (int level = 0; level <= 2; level++) {
			int c = 1 << level, middle = GroundPatch.extent(terrain) / GroundPatch.size(level), all = GroundPatch.CELLS * GroundPatch.CELLS;
			PlanetClimate climate = PlanetClimate.of(universe, giant);
			GroundPatch told = GroundPatch.build(universe, terrain, climate, new Numbers(false), pos -> summary, CubeFace.POS_Y, level, middle, middle, null);
			int tops = 0, undersides = 0;
			double lava = 0;

			for (int quad = 0; quad < told.ground().count(); quad++) {
				float[] p = Arrays.copyOfRange(told.ground().places(), quad * GroundPatch.Quads.PLACE, (quad + 1) * GroundPatch.Quads.PLACE);
				int way = told.ground().ways()[quad];

				if (way == GroundPatch.UP && p[1] < sea && p[1] > sea - 1) {
					assertEquals(0, told.ground().colors()[quad] >>> 24, "drawn where the game draws the chunks too");
					lava += p[3] * p[4];
					continue;
				}

				assertTrue(p[1] >= base, "nothing under the deck: a quad " + (p[1] - r) + " up");
				tops += way == GroundPatch.UP && p[1] == r + 6 ? 1 : 0;
				undersides += way == GroundPatch.DOWN && p[1] == base ? 1 : 0;
			}

			assertEquals(all / 2, tops, "the deck, over half of each chunk, level " + level);
			assertEquals(all / 2, undersides, "and its underside, level " + level);
			int from = -GroundPatch.extent(terrain) + middle * GroundPatch.size(level), over = Math.min(sea, from + GroundPatch.size(level)) - Math.max(-sea, from);
			assertEquals(over * over, lava, 1e-3, "and the sea under all of it, up to its own edges, level " + level);
			GroundPatch before = GroundPatch.build(universe, terrain, climate, new Numbers(false), pos -> old, CubeFace.POS_Y, level, middle, middle, null),
					seed = GroundPatch.build(universe, terrain, climate, new Numbers(false), null, CubeFace.POS_Y, level, middle, middle, null);
			assertArrayEquals(seed.ground().places(), before.ground().places(), "one told of without a deck, level " + level);
		}

		// The sea ends where the neighboring faces' begin: a square as wide as it is high.
		int top = GroundPatch.topLevel(terrain);
		GroundPatch whole = GroundPatch.build(universe, terrain, null, null, null, CubeFace.POS_Y, top, 0, 0, null);
		double lava = 0;

		for (int quad = 0; quad < whole.ground().count(); quad++) {
			float[] p = Arrays.copyOfRange(whole.ground().places(), quad * GroundPatch.Quads.PLACE, (quad + 1) * GroundPatch.Quads.PLACE);
			lava += whole.ground().ways()[quad] == GroundPatch.UP && p[1] < sea && p[1] > sea - 1 ? p[3] * p[4] : 0;
		}

		assertEquals(4.0 * sea * sea, lava, 1e-3, "all of the sea in one patch of the whole face");
	}

	/** A step of the real ground shows its top block's side, and below that what is under it: here snow lying on grass, and earth. */
	@Test
	void stepsShowWhatIsUnderTheirTops() {
		int snow = Block.getId(Blocks.SNOW.defaultBlockState()), grass = Block.getId(Blocks.GRASS_BLOCK.defaultBlockState().setValue(BlockStateProperties.SNOWY, true));
		int dirt = Block.getId(Blocks.DIRT.defaultBlockState()), stone = Block.getId(Blocks.STONE.defaultBlockState());
		int[] summary = new int[RealGround.SIZE];

		for (int column = 0; column < 256; column++) {
			boolean high = (column & 15) < 8;
			// (Snow lying on the ground counts as a block of it.)
			int[] numbers = high ? new int[] {12, snow, 0, 0, 0, dirt, grass, PlanetBiome.TAIGA.ordinal() + 1, 0} : new int[] {6, stone, 0, 0, 0, stone, stone, PlanetBiome.TAIGA.ordinal() + 1, 0};
			System.arraycopy(numbers, 0, summary, column * RealGround.PER_COLUMN, numbers.length);
		}

		Universe universe = Universe.forSeed(42);
		PlanetTerrain terrain = PlanetTerrain.of(HOME);
		int middle = GroundPatch.extent(terrain) / GroundPatch.CELLS, r = HOME.halfWidth(), originX = HOME.faceTransform(CubeFace.POS_Y).originX();
		GroundPatch patch = GroundPatch.build(universe, terrain, PlanetClimate.of(universe, HOME), new Numbers(false), pos -> summary, CubeFace.POS_Y, 0, middle, middle, null);
		int steps = 0;

		for (int quad = 0; quad < patch.ground().count(); quad++) {
			float[] p = Arrays.copyOfRange(patch.ground().places(), quad * GroundPatch.Quads.PLACE, (quad + 1) * GroundPatch.Quads.PLACE);
			int way = patch.ground().ways()[quad], sprite = patch.ground().sprites()[quad], x = originX + (int) p[0] & 15;

			if (way == GroundPatch.UP) {
				assertEquals(x < 8 ? snow : stone, sprite);
				assertEquals(r + (x < 8 ? 11 : 6), p[1]);
			} else if (way == GroundPatch.EAST && x == 8 && p[1] >= r + 6) {
				boolean top = p[1] == r + 10;
				assertEquals(top ? 1 : 4, p[4], "how high its side is from " + (p[1] - r));
				assertEquals(top ? grass : dirt, sprite, "its side from " + (p[1] - r));
				steps++;
			}
		}

		assertTrue(steps >= 2 * (GroundPatch.CELLS - 1), "sides of steps: " + steps);
	}

	/** Ground from the seed has snow lying on it and its seas frozen over where the game's weather would have it so, and only there (but for a frozen ocean's own ice). */
	@Test
	void snowLiesWhereItFalls() {
		Universe universe = Universe.forSeed(42);
		PlanetTerrain terrain = PlanetTerrain.of(HOME);
		PlanetClimate climate = PlanetClimate.of(universe, HOME);
		GroundTops generated = new GroundTops(universe, HOME, CubeFace.POS_Y);
		int patches = 2 * GroundPatch.extent(terrain) / GroundPatch.CELLS, snow = Block.getId(Blocks.SNOW.defaultBlockState());
		int seas = 0;

		for (int i = 2; i < patches - 2; i += 3) {
			for (int j = 2; j < patches - 2; j += 3) {
				for (boolean frost : new boolean[] {false, true}) {
					GroundPatch patch = GroundPatch.build(universe, terrain, climate, new Numbers(frost), null, CubeFace.POS_Y, 0, i, j, null);
					float[] highest = new float[GroundPatch.CELLS * GroundPatch.CELLS];
					int[] shown = new int[highest.length];

					for (int quad = 0; quad < patch.ground().count(); quad++) {
						int cell = patch.ground().cells()[quad];
						float y = patch.ground().places()[quad * GroundPatch.Quads.PLACE + 1];

						if (patch.ground().ways()[quad] == GroundPatch.UP && y > highest[cell]) {
							highest[cell] = y;
							shown[cell] = patch.ground().sprites()[quad];
						}
					}

					seas += frost ? 0 : patch.water().count();
					assertTrue(!frost || patch.water().count() == 0, "seas should be frozen over");
					TreeSet<String> bare = new TreeSet<>();

					for (int cell = 0; cell < shown.length; cell++) {
						int sprite = shown[cell], x = -GroundPatch.extent(terrain) + i * GroundPatch.CELLS + cell / GroundPatch.CELLS, z = -GroundPatch.extent(terrain) + j * GroundPatch.CELLS + cell % GroundPatch.CELLS;

						// (Ice shows no texture: the water under it shows through. Nor does the ground where a cave opens in it. And past the face's edge there is nothing.)
						boolean ice = sprite == -1 && highest[cell] == HOME.halfWidth() + PlanetTerrain.SEA_LEVEL_OFFSET;

						if (frost && sprite != 0 && sprite != -1 && sprite != snow || !frost && sprite == snow) {
							bare.add(Block.stateById(sprite).toString());
						} else if (!frost && ice && !generated.iced(climate.surfaceBiome(CubeFace.POS_Y, x, z, terrain.roughOffset(CubeFace.POS_Y, x, z)))) {
							bare.add("ice");
						}
					}

					assertTrue(bare.isEmpty(), (frost ? "bare in the frost: " : "with no frost: ") + bare);
				}
			}
		}

		assertTrue(seas > 100, "seas: " + seas);
	}

	/** A sea frozen over is the open one with a block of ice for its surface: the same floor under it, by the seed or as the server tells of it. */
	@Test
	void iceIsALidOverItsSea() {
		Universe universe = Universe.forSeed(42);
		PlanetTerrain terrain = PlanetTerrain.of(HOME);
		PlanetClimate climate = PlanetClimate.of(universe, HOME);
		int patches = 2 * GroundPatch.extent(terrain) / GroundPatch.CELLS, r = HOME.halfWidth(), sea = r + PlanetTerrain.SEA_LEVEL_OFFSET, lids = 0;
		int ice = Block.getId(Blocks.ICE.defaultBlockState()), water = Block.getId(Blocks.WATER.defaultBlockState());
		int[] summary = new int[RealGround.SIZE];

		for (int column = 0; column < 256; column++) {
			int[] numbers = {PlanetTerrain.SEA_LEVEL_OFFSET, ice, 0, 0, 0, ice, ice, PlanetBiome.FROZEN_OCEAN.ordinal() + 1, 0};
			System.arraycopy(numbers, 0, summary, column * RealGround.PER_COLUMN, numbers.length);
		}

		for (int i = 3; i < patches - 3; i += 2) {
			for (int j = 3; j < patches - 3; j += 2) {
				GroundPatch open = GroundPatch.build(universe, terrain, climate, new Numbers(false), null, CubeFace.POS_Y, 0, i, j, null);
				GroundPatch frozen = GroundPatch.build(universe, terrain, climate, new Numbers(true), null, CubeFace.POS_Y, 0, i, j, null);
				int surfaces = tops(open.water(), sea - 1 / 9f, water), floors = floors(open);
				// (Where a deep cave opens, the ground shows no texture either.)
				assertEquals(surfaces, tops(frozen.ground(), sea, -1) - tops(open.ground(), sea, -1), "as much ice as there was water");
				assertEquals(floors, floors(frozen), "the floor goes on under it");
				assertEquals(0, frozen.water().count());

				if (surfaces == GroundPatch.CELLS * GroundPatch.CELLS) {
					GroundPatch told = GroundPatch.build(universe, terrain, climate, new Numbers(false), pos -> summary, CubeFace.POS_Y, 0, i, j, null);
					assertEquals(surfaces, tops(told.ground(), sea, -1), "ice the server tells of");
					assertEquals(floors, floors(told), "the seed's floor under it");
					lids++;

					// Where open water begins beside it, its side shows: a block of it, two rows to a strip.
					GroundPatch strips = GroundPatch.build(universe, terrain, climate, new Numbers(false, 4), null, CubeFace.POS_Y, 0, i, j, null);
					GroundPatch.Quads all = strips.ground();
					int sides = 0;
					assertEquals(surfaces / 2, tops(all, sea, -1));
					assertEquals(surfaces / 2, tops(strips.water(), sea - 1 / 9f, water));

					for (int quad = 0; quad < all.count(); quad++) {
						if (all.sprites()[quad] == -1 && all.ways()[quad] >= GroundPatch.EAST) {
							assertEquals(sea - 1, all.places()[quad * GroundPatch.Quads.PLACE + 1]);
							assertEquals(1, all.places()[quad * GroundPatch.Quads.PLACE + 4], "its sides are a block high");
							sides++;
						}
					}

					assertEquals(GroundPatch.CELLS / 8 * 2 * GroundPatch.CELLS, sides);
				}
			}
		}

		assertTrue(lids > 0, "no patch was all sea");
	}

	/** How many level quads there are at a height that show a texture (-1 for none, as ice). */
	private static int tops(GroundPatch.Quads quads, float height, int sprite) {
		int count = 0;

		for (int quad = 0; quad < quads.count(); quad++) {
			count += quads.ways()[quad] == GroundPatch.UP && quads.sprites()[quad] == sprite && Math.abs(quads.places()[quad * GroundPatch.Quads.PLACE + 1] - height) < 0.01f ? 1 : 0;
		}

		return count;
	}

	/** How many of a patch's quads are a sea's floor. */
	private static int floors(GroundPatch patch) {
		int count = 0;

		for (int quad = 0; quad < patch.ground().count(); quad++) {
			count += patch.ground().ways()[quad] == GroundPatch.UP && patch.ground().colors()[quad] >>> 24 == 0 ? 1 : 0;
		}

		return count;
	}

	/** What the server tells of a face's map where its ground is level all over: each column whose top block the face holds. */
	private static GroundPatch.Known level(CubeFace face, int height, BlockState top, PlanetBiome biome) {
		FaceTransform map = HOME.faceTransform(face);
		int block = Block.getId(top);
		return pos -> {
			int[] summary = new int[RealGround.SIZE];

			for (int column = 0; column < 256; column++) {
				int x = ChunkPos.getX(pos) * 16 + (column & 15), z = ChunkPos.getZ(pos) * 16 + (column >> 4);

				if (map.holdsPlotCell(x, map.originY() + HOME.halfWidth() + height - 1, z)) {
					System.arraycopy(new int[] {height, block, 0, 0, 0, height - 1, top.is(Blocks.WATER) ? 0 : block, biome.ordinal() + 1, 0}, 0, summary, column * RealGround.PER_COLUMN, 9);
				}
			}

			return summary;
		};
	}

	/** How far a ray in the body's own coordinates goes until it meets the front of one of the quads of a face's patch (at most {@code best}); its shading goes to {@code shade}. */
	private static double hit(GroundPatch.Quads quads, CubeFace face, Vector3d from, Vector3d way, double best, int[] shade) {
		Vector3d at = face.bodyToLocal().apply(from, new Vector3d()), to = face.bodyToLocal().apply(way, new Vector3d());
		float[] low = new float[3], high = new float[3];

		for (int quad = 0; quad < quads.count(); quad++) {
			int facing = quads.ways()[quad], axis = facing < GroundPatch.EAST ? 1 : facing < GroundPatch.SOUTH ? 0 : 2;
			double along = to.get(axis) * (facing % 2 == 0 ? 1 : -1);

			// (Seas' undersides, and the walls in the ground, are not what one sees from over it.)
			if (along >= 0 || quads.sprites()[quad] < -1) {
				continue;
			}

			quads.corner(quad, 0, low);
			quads.corner(quad, 2, high);
			double far = (low[axis] - at.get(axis)) / to.get(axis);
			boolean in = far >= 0 && far < best;

			for (int k = 0; k < 3 && in; k++) {
				double there = at.get(k) + far * to.get(k);
				in = k == axis || there >= Math.min(low[k], high[k]) - 1e-6 && there <= Math.max(low[k], high[k]) + 1e-6;
			}

			if (in) {
				best = far;
				shade[0] = quads.colors()[quad] & 0xFF;
			}
		}

		return best;
	}

	/**
	 * Where the ground of two faces is as high it meets right on the cube's edge, each drawn at any level of detail, by the seed's rules and as the server tells of it: looked at from
	 * outside there are only tops, no sides and no gap. (Until 2026-12-27 the last block before the edge was a gap in seas, and a dark side on land.) The last block is drawn by the face whose
	 * own it is alone, as the real blocks there are: either face's ground may be real blocks beside the other's far ground.
	 */
	@Test
	void theGroundOfTwoFacesMeetsOnTheEdge() {
		Universe universe = Universe.forSeed(42);
		PlanetTerrain terrain = PlanetTerrain.of(HOME);
		PlanetClimate climate = PlanetClimate.of(universe, HOME);
		int r = HOME.halfWidth(), e = GroundPatch.extent(terrain), seas = 0;
		record Case(String name, int height, @Nullable BlockState top, double surface, PlanetBiome biome) {
		}
		List<Case> cases = List.of(
				new Case("sea", PlanetTerrain.SEA_LEVEL_OFFSET, Blocks.WATER.defaultBlockState(), PlanetTerrain.SEA_LEVEL_OFFSET - 1 / 9.0, PlanetBiome.OCEAN),
				new Case("frozen sea", PlanetTerrain.SEA_LEVEL_OFFSET, Blocks.ICE.defaultBlockState(), PlanetTerrain.SEA_LEVEL_OFFSET, PlanetBiome.FROZEN_OCEAN),
				new Case("plain", 1, Blocks.GRASS_BLOCK.defaultBlockState(), 1, PlanetBiome.PLAINS), new Case("high plain", 6, Blocks.SAND.defaultBlockState(), 6, PlanetBiome.DESERT),
				new Case("sea by the seed", PlanetTerrain.SEA_LEVEL_OFFSET, null, PlanetTerrain.SEA_LEVEL_OFFSET - 1 / 9.0, PlanetBiome.OCEAN));

		for (Case one : cases) {
			Map<List<Object>, GroundPatch> patches = new HashMap<>();
			double top = r + one.surface;

			for (CubeFace face : CubeFace.ALL) {
				for (CubeFace other : CubeFace.ALL) {
					if (other.ordinal() <= face.ordinal() || other == face.opposite()) {
						continue;
					}

					Vector3d up = new Vector3d(face.normalX(), face.normalY(), face.normalZ()), out = new Vector3d(other.normalX(), other.normalY(), other.normalZ()), along = up.cross(out, new Vector3d());
					CubeFace owner = CubeFace.owner(up.x + out.x, up.y + out.y, up.z + out.z);

					for (double s : new double[] {-0.81 * r, -0.33 * r, 5.5, 0.52 * r, 0.9 * r}) {
						// (By the seed, only where it has deep seas on both sides.)
						if (one.top == null && !(deep(terrain, face, up, out, along, s) && deep(terrain, other, out, up, along, s))) {
							continue;
						}

						seas += one.top == null ? 1 : 0;

						for (int levels = 0; levels < 16; levels++) {
							int[] shade = new int[1];
							Set<GroundPatch> near = new HashSet<>();

							for (int k = 0; k < 4; k++) {
								CubeFace its = k < 2 ? face : other;
								int level = k < 2 ? levels & 3 : levels >> 2;
								// (The one the last columns are in, and the one those before them are.)
								Vector3d edge = its.bodyToLocal().apply(new Vector3d(k < 2 ? out : up).mul(top - (k % 2 == 0 ? 0.5 : 4)).fma(s, along), new Vector3d());
								int i = Math.floorDiv((int) Math.floor(edge.x) + e, GroundPatch.size(level)), j = Math.floorDiv((int) Math.floor(edge.z) + e, GroundPatch.size(level));
								near.add(patches.computeIfAbsent(List.of(its, level, i, j), key -> GroundPatch.build(universe, terrain, climate, new Numbers(false),
										one.top == null ? null : level(its, one.height, one.top, one.biome), its, level, i, j, null)));
							}

							for (double aside = -1.95; aside < 2; aside += 0.1) {
								Vector3d from = new Vector3d(up).mul(top + 10 + aside).fma(top + 10 - aside, out).fma(s, along), way = new Vector3d(up).add(out).negate();
								// Where it comes down on a face's surface, and which face's that is to draw: the owner's right on the edge, else that whose surface it is.
								double down = 10 + Math.abs(aside), far = Double.MAX_VALUE, others = Double.MAX_VALUE, last = 1 - (one.height - one.surface);
								CubeFace draws = 2 * Math.abs(aside) < last ? owner : aside > 0 ? face : other;

								for (GroundPatch patch : near) {
									if (patch.face() == draws) {
										far = hit(patch.ground(), patch.face(), from, way, far, shade);
										far = hit(patch.water(), patch.face(), from, way, far, shade);
									} else {
										others = hit(patch.ground(), patch.face(), from, way, others, new int[1]);
										others = hit(patch.water(), patch.face(), from, way, others, new int[1]);
									}
								}

								String where = one.name + " between " + face + " and " + other + " at " + s + ", levels " + (levels & 3) + " and " + (levels >> 2) + ", " + aside + " aside";
								assertEquals(down, far, 1e-4, where);
								assertTrue(others > down + 0.1, "drawn by both faces: " + where + ", " + (others - down) + " behind");
								// (A side would be a fifth darker at least; ice from afar is a tenth darker than its texture.)
								assertTrue(shade[0] > 0.85 * 0x80, "shaded as a top: " + where + ", " + shade[0]);
							}
						}
					}
				}
			}
		}

		assertTrue(seas > 5, "edges in seas by the seed: " + seas);
	}

	/** Whether there is a deep sea by the seed on one side of a place on an edge. */
	private static boolean deep(PlanetTerrain terrain, CubeFace face, Vector3d up, Vector3d out, Vector3d along, double s) {
		boolean deep = true;

		for (int in = 1; in < 24; in += 2) {
			for (int by = -10; by <= 10; by += 2) {
				Vector3d at = face.bodyToLocal().apply(new Vector3d(out).mul(HOME.halfWidth() - in).fma(s + by, along), new Vector3d());
				deep &= terrain.groundOffset(face, (int) Math.floor(at.x), (int) Math.floor(at.z)) < PlanetTerrain.SEA_LEVEL_OFFSET - 2;
			}
		}

		return deep;
	}

	@Test
	void sidesShowWhatTheNeighborDoesNotCover() {
		int deep = 0;
		// A neighbor two lower: the top two cells' side shows.
		assertArrayEquals(new int[] {68, 70}, GroundPatch.exposed(10, 70, GroundPatch.covers(68, 10, 0, 0, deep)));
		// A neighbor as high or higher: nothing.
		assertArrayEquals(new int[0], GroundPatch.exposed(10, 70, GroundPatch.covers(72, 10, 0, 0, deep)));
		// No ground next to it: the whole column (down to where it is never seen).
		assertArrayEquals(new int[] {40, 70}, GroundPatch.exposed(40, 70, GroundPatch.covers(PlanetTerrain.NO_GROUND, 0, 0, 0, 40)));
		// Near an edge, the neighbor holds no cells below 60 (another face's, maybe air): the side shows there too.
		assertArrayEquals(new int[] {50, 60, 68, 70}, GroundPatch.exposed(50, 70, GroundPatch.covers(68, 60, 0, 0, 40)));
		// A crown beside a crown: only what sticks out over or under the neighbor's.
		assertArrayEquals(new int[] {74, 75, 78, 80}, GroundPatch.exposed(74, 80, GroundPatch.covers(70, 10, 75, 78, deep)));
	}

	/** Each quad's corners go counter-clockwise seen from the side it faces, so that it is seen from there, and not from behind. */
	@Test
	void quadsAreSeenFromTheSideTheyFace() {
		int[][] facing = {{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};

		for (int way = 0; way < 6; way++) {
			GroundPatch.Quads quads = new GroundPatch.Quads(1, new float[] {5, 6, 7, 2, 3}, new byte[] {(byte) way}, new int[1], new byte[1], new int[1], new short[1]);
			float[][] corners = new float[4][3];

			for (int k = 0; k < 4; k++) {
				quads.corner(0, k, corners[k]);
			}

			Vector3f along = new Vector3f(corners[1]).sub(corners[0][0], corners[0][1], corners[0][2]), up = new Vector3f(corners[3]).sub(corners[0][0], corners[0][1], corners[0][2]);
			assertEquals(new Vector3f(facing[way][0], facing[way][1], facing[way][2]).mul(6), along.cross(up), "way " + way);
			assertEquals(new Vector3f(corners[1]).add(corners[3][0], corners[3][1], corners[3][2]).sub(corners[0][0], corners[0][1], corners[0][2]), new Vector3f(corners[2]), "way " + way);
		}
	}

	/** Level ground 10 blocks over the seas (which are at 100), all of one biome, with bamboo (in a bamboo jungle) on this much of it. */
	private record Meadow(PlanetBiome biome, double bamboo) implements FarTrees.Land {
		Meadow(PlanetBiome biome) {
			this(biome, 0);
		}

		@Override
		public double bambooAt(int lx, int lz) {
			return bamboo;
		}

		@Override
		public int seaTop() {
			return 100;
		}

		@Override
		public int footAt(int lx, int lz) {
			return 110;
		}

		@Override
		public PlanetBiome biomeAt(int lx, int lz, int foot) {
			return biome;
		}

		@Override
		public boolean steepAt(int lx, int lz, int foot) {
			return false;
		}

		@Override
		public boolean snowsAt(PlanetBiome biome, int lx, int ly, int lz) {
			return false;
		}
	}

	private static int covered(PlanetBiome biome) {
		FarTrees.Canopy canopy = new FarTrees.Canopy();
		int covered = 0;

		if (canopy.grow(7, CubeFace.POS_Y, 0, 0, 64, new Meadow(biome))) {
			for (int k = 0; k < 64 * 64; k++) {
				covered += canopy.high[k] != 0 ? 1 : 0;
				assertTrue(canopy.high[k] == 0 || canopy.high[k] > canopy.low[k] && canopy.low[k] >= 110, "leaves over the ground");
			}
		}

		return covered;
	}

	/** Forests have trees standing on the ground, plains hardly any, deserts none; about as much of the ground under them as coarse columns take it to be. */
	@Test
	void treesGrowWhereTheBiomeGrowsThem() {
		int forest = covered(PlanetBiome.FOREST), plains = covered(PlanetBiome.PLAINS);
		assertTrue(forest > 64 * 64 / 3, "crowns should cover much of a forest: " + forest);
		assertTrue(plains < 64 * 64 / 10, "crowns should cover little of the plains: " + plains);
		assertEquals(0, covered(PlanetBiome.DESERT));

		for (PlanetBiome biome : PlanetBiome.values()) {
			assertEquals(FarTrees.cover(biome), covered(biome) / (64.0 * 64), 0.12, "share of the ground under trees in " + biome);
		}
	}

	/** Bamboo takes as much of the ground as the game's noise gives it, stands from the ground up, and leaves giant trees no room where it is thick. */
	@Test
	void bambooStandsThickInItsJungles() {
		int side = 64, giants = 0;

		for (double share : new double[] {0, 0.1, 0.45}) {
			FarTrees.Land land = new Meadow(PlanetBiome.BAMBOO_JUNGLE, share);
			FarTrees.Canopy canopy = new FarTrees.Canopy();
			boolean any = canopy.bamboo(7, CubeFace.POS_Y, 0, 0, side, land, canopy.grow(7, CubeFace.POS_Y, 0, 0, side, land));
			int stalks = 0, trees = 0;
			assertTrue(any, "something grows");

			for (int k = 0; k < side * side; k++) {
				if (canopy.high[k] != 0 && canopy.kind[k] == FarTrees.Kind.BAMBOO.ordinal()) {
					stalks++;
					assertEquals(110, canopy.low[k], "bamboo stands on the ground");
					assertTrue(canopy.high[k] >= 115 && canopy.high[k] <= 126, "as high as the game's: " + canopy.high[k]);
				}

				trees += canopy.trunk[k] != 0 ? 1 : 0;
			}

			if (share == 0) {
				giants = trees;
				assertEquals(0, stalks);
			} else if (share == 0.45) {
				// (Bushes over some of it hide what stands under them.)
				assertEquals(share, stalks / (double) (side * side), 0.12, "share of the ground with bamboo");
				assertTrue(trees * 4 < giants, "trees with no bamboo " + giants + ", with much " + trees);
			}
		}

		double most = 0, least = 1;

		for (int x = 0; x < 4000; x += 16) {
			double share = FarTrees.bamboo(21_000_000 + x, -13);
			assertEquals(share, FarTrees.bamboo(21_000_000 + x + 15, -1), "one share for a chunk");
			most = Math.max(most, share);
			least = Math.min(least, share);
		}

		assertTrue(least == 0 && most > 0.3 && most < 0.6, "from none to thick: " + least + " to " + most);
	}

	/** Trees over the border of two patches are the same trees in both. */
	@Test
	void patchesAgreeOnTheTreesOverTheirBorder() {
		FarTrees.Land land = new Meadow(PlanetBiome.TAIGA);
		FarTrees.Canopy whole = new FarTrees.Canopy(), part = new FarTrees.Canopy();
		assertTrue(whole.grow(7, CubeFace.POS_Y, -40, -40, 100, land) && part.grow(7, CubeFace.POS_Y, -7, 3, 34, land));

		for (int x = 0; x < 34; x++) {
			for (int z = 0; z < 34; z++) {
				int there = (x + 33) * 100 + z + 43, here = x * 34 + z;
				assertEquals(whole.high[there], part.high[here], "the crown over " + (x - 7) + ", " + (z + 3));
				assertEquals(whole.trunk[there], part.trunk[here], "the trunk at " + (x - 7) + ", " + (z + 3));

				if (whole.high[there] != 0) {
					assertEquals(whole.low[there], part.low[here]);
					assertEquals(whole.kind[there], part.kind[here]);
				}
			}
		}
	}

	/** Under water, a sea's floor is lit as the game lights it there: one sky light less a block of water over it. */
	@Test
	void deepFloorsAreDark() {
		assertEquals(15, GroundPatch.under(0));
		assertEquals(10, GroundPatch.under(5));
		assertEquals(0, GroundPatch.under(60));
	}
}
