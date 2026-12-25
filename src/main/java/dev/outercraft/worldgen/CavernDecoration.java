package dev.outercraft.worldgen;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.worldgen.features.AquaticFeatures;
import net.minecraft.data.worldgen.features.TreeFeatures;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;

import dev.outercraft.universe.BodySpec;

/**
 * What is put into frozen worlds' caverns once their ground is there (see {@link FrozenCaverns}): trees on their floors, and in
 * their buried sea a reef and now and then sunken treasure. The game's own decoration only knows the surface, far above.
 */
public final class CavernDecoration {
	/** Trees per chunk tried on the floors of the caverns, and the chance each grows. */
	private static final int TREE_TRIES = 10;
	private static final double TREE_CHANCE = 0.7;
	/** Room a cavern tree needs over the floor, and the most worth looking for. */
	private static final int TREE_ROOM = 7, AZALEA_ROOM = 9, TALL_TREE_ROOM = 14;

	/** Tries a chunk at the floors of a frozen world's buried sea and lakes, for reef, kelp and seagrass. */
	private static final int REEF_TRIES = 36;
	/** Water at least this deep (in cells over the floor) for coral, and the second for kelp; lakes and shallows get only seagrass. */
	private static final int REEF_DEPTH = 5, KELP_DEPTH = 8;
	/** The chance a chunk of the buried sea has a chest of sunken treasure on its floor. */
	private static final double TREASURE_CHANCE = 1 / 30.0;
	/** Seeds the buried sea floor's tries, with the body's seed. */
	private static final long SEA_FLOOR_SEED = 0x5EA5_EEF5L;

	private CavernDecoration() {
	}

	/**
	 * A few trees on the grass and moss of a frozen world's caverns, where there is room over the
	 * floor: azaleas, oaks and birches, and big oaks where the ceiling is high.
	 */
	static void growTrees(WorldGenLevel level, ChunkGenerator generator, ChunkPos chunkPos, GroundColumn column, FrozenCaverns caverns) {
		int originY = column.transform().originY();
		int top = originY + caverns.highestCell(), bottom = originY + caverns.lowestCell();
		var features = level.registryAccess().lookupOrThrow(Registries.FEATURE);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

		for (int i = 0; i < TREE_TRIES; i++) {
			long h = PlanetUnderground.hash(column.body().seed() ^ 0x7EE5_CA7EL, chunkPos.x(), i, chunkPos.z());

			if (PlanetUnderground.unit(h) >= TREE_CHANCE) {
				continue;
			}

			// Well inside the chunk, so the crown stays in reach of the decoration.
			int x = chunkPos.getMinBlockX() + 3 + (int) (10 * PlanetUnderground.unit(h * 3 + 1));
			int z = chunkPos.getMinBlockZ() + 3 + (int) (10 * PlanetUnderground.unit(h * 5 + 2));

			for (int y = top; y > bottom; y--) {
				BlockState floor = level.getBlockState(pos.set(x, y, z));

				if (!floor.is(Blocks.GRASS_BLOCK) && !floor.is(Blocks.MOSS_BLOCK)) {
					continue;
				}

				int room = 0;

				while (room < TALL_TREE_ROOM) {
					BlockState above = level.getBlockState(pos.set(x, y + 1 + room, z));

					if (!above.isAir() && !above.canBeReplaced()) {
						break;
					}

					room++;
				}

				// Moss on a ceiling (the game's own lush cave decoration puts it there), or a floor with
				// too little room: look lower.
				if (room < TREE_ROOM) {
					continue;
				}

				double roll = PlanetUnderground.unit(h * 7 + 3);
				ResourceKey<Feature> tree = room >= TALL_TREE_ROOM && roll < 0.15 ? TreeFeatures.FANCY_OAK
						: roll < 0.5 && room >= AZALEA_ROOM ? TreeFeatures.AZALEA_TREE : roll < 0.75 ? TreeFeatures.OAK : TreeFeatures.BIRCH;
				WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(h));
				BlockPos at = new BlockPos(x, y + 1, z);
				features.get(tree).ifPresent(feature -> feature.value().place(level, generator, random, at));
				break;
			}
		}
	}

	/**
	 * The buried sea's floor: the game's own coral (trees, claws and mounds, with sea pickles among
	 * them), kelp and seagrass, and now and then a chest of sunken treasure (the game's buried treasure,
	 * always with a Heart of the Sea). Lakes get a little seagrass. The game's own features for these
	 * are placed by heightmaps, which find the surface far above, so they are placed here at the floor.
	 */
	static void fillSea(WorldGenLevel level, ChunkGenerator generator, ChunkPos chunkPos, GroundColumn column, FrozenCaverns caverns) {
		int waterTop = column.transform().originY() + caverns.topWaterCell(), bottom = column.transform().originY() + caverns.lowestCell();
		var features = level.registryAccess().lookupOrThrow(Registries.FEATURE);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		long seed = column.body().seed() ^ SEA_FLOOR_SEED;

		for (int i = 0; i <= REEF_TRIES; i++) {
			long h = PlanetUnderground.hash(seed, chunkPos.x(), i, chunkPos.z());
			int[] spot = floorTry(h, chunkPos.x(), chunkPos.z());
			int x = spot[0], z = spot[1];
			int floor = seaFloor(level, pos, x, z, waterTop, bottom);

			if (floor == Integer.MIN_VALUE) {
				continue;
			}

			int depth = waterTop - floor;
			BlockPos at = new BlockPos(x, floor + 1, z);
			WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(h));
			boolean sea = level.getBiome(at).is(Biomes.WARM_OCEAN);

			// The last try is for treasure.
			if (i == REEF_TRIES) {
				if (sea && depth >= 3 && treasureSpot(column.body(), chunkPos.x(), chunkPos.z()) != null) {
					sinkTreasure(level, at, random);
				}

				continue;
			}

			double roll = PlanetUnderground.unit(h * 7 + 3);
			ResourceKey<Feature> feature = !sea || depth < REEF_DEPTH ? (roll < 0.5 ? AquaticFeatures.SEAGRASS_SHORT : null)
					: roll < 0.32 ? AquaticFeatures.WARM_OCEAN_VEGETATION : roll < 0.55 && depth >= KELP_DEPTH ? AquaticFeatures.KELP
					: roll < 0.9 ? AquaticFeatures.SEAGRASS_MID : AquaticFeatures.SEA_PICKLE;

			if (feature != null) {
				features.get(feature).ifPresent(f -> f.value().place(level, generator, random, at));
			}
		}
	}

	/**
	 * The top of a sea or lake floor in a column of a frozen world's cavern layer: the highest sand,
	 * gravel or clay under water that reaches up to the water line; or {@link Integer#MIN_VALUE} where
	 * there is no such water over the column.
	 */
	private static int seaFloor(WorldGenLevel level, BlockPos.MutableBlockPos pos, int x, int z, int waterTop, int bottom) {
		if (!level.getBlockState(pos.set(x, waterTop, z)).is(Blocks.WATER)) {
			return Integer.MIN_VALUE;
		}

		for (int y = waterTop - 1; y > bottom; y--) {
			BlockState state = level.getBlockState(pos.set(x, y, z));

			if (!state.is(Blocks.WATER)) {
				return state.is(Blocks.SAND) || state.is(Blocks.GRAVEL) || state.is(Blocks.CLAY) ? y : Integer.MIN_VALUE;
			}
		}

		return Integer.MIN_VALUE;
	}

	/** A chest of sunken treasure, waterlogged on the sea floor, with the game's buried treasure in it. */
	private static void sinkTreasure(WorldGenLevel level, BlockPos at, RandomSource random) {
		BlockState chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.Plane.HORIZONTAL.getRandomDirection(random))
				.setValue(ChestBlock.WATERLOGGED, true);
		level.setBlock(at, chest, Block.UPDATE_CLIENTS);
		RandomizableContainer.setBlockEntityLootTable(level, random, at, BuiltInLootTables.BURIED_TREASURE);
	}

	/**
	 * Where a chunk of a frozen world's buried sea has its chest of sunken treasure, as block x and z,
	 * if its roll comes up (else null). The chest is only there if that spot is warm ocean at least
	 * three blocks deep, on sand, gravel or clay.
	 */
	public static int @Nullable [] treasureSpot(BodySpec body, int chunkX, int chunkZ) {
		long h = PlanetUnderground.hash(body.seed() ^ SEA_FLOOR_SEED, chunkX, REEF_TRIES, chunkZ);
		return PlanetUnderground.unit(h * 11 + 7) < TREASURE_CHANCE ? floorTry(h, chunkX, chunkZ) : null;
	}

	/** Where one of a chunk's tries on the buried sea floor is, as block x and z, from its hash. */
	private static int[] floorTry(long h, int chunkX, int chunkZ) {
		return new int[] {chunkX * 16 + 2 + (int) (12 * PlanetUnderground.unit(h * 3 + 1)), chunkZ * 16 + 2 + (int) (12 * PlanetUnderground.unit(h * 5 + 2))};
	}
}
