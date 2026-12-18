package dev.outercraft.lod;

import java.util.EnumMap;
import java.util.Map;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import dev.outercraft.math.CubeFace;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetUnderground;

/**
 * Trees for the far ground, from the seed alone: of the kinds the game's decoration grows in each
 * biome and about as many, but not where it grows them (that takes running the decoration itself on the
 * real chunk). Spots for trees lie on a grid of {@link #GRID}-block cells, one possible spot in each at a
 * place hashed from the body's seed, taken with a chance that gives the biome its number of trees.
 */
final class FarTrees {
	/** Each cell of this many blocks a side may hold one tree. */
	private static final int GRID = 4;

	/** The widest crown, in blocks from the trunk. */
	private static final int REACH = 3;

	/**
	 * @param trunk the lowest and how many more blocks a trunk may be
	 * @param radius how far the crown reaches from the trunk (its corners left off)
	 * @param crown how many blocks deep the crown is, from the top of the tree down
	 */
	enum Kind {
		OAK(() -> Blocks.OAK_LOG, () -> Blocks.OAK_LEAVES, 4, 3, 2, 4),
		BIRCH(() -> Blocks.BIRCH_LOG, () -> Blocks.BIRCH_LEAVES, 5, 3, 2, 4),
		SPRUCE(() -> Blocks.SPRUCE_LOG, () -> Blocks.SPRUCE_LEAVES, 6, 4, 2, 7),
		JUNGLE(() -> Blocks.JUNGLE_LOG, () -> Blocks.JUNGLE_LEAVES, 8, 6, 3, 4),
		ACACIA(() -> Blocks.ACACIA_LOG, () -> Blocks.ACACIA_LEAVES, 5, 3, 3, 2),
		DARK_OAK(() -> Blocks.DARK_OAK_LOG, () -> Blocks.DARK_OAK_LEAVES, 6, 3, 3, 4),
		/** Phase 8f: a fungal world's huge fungi and giant mushrooms (their hats and caps as the crown). */
		CRIMSON(() -> Blocks.CRIMSON_STEM, () -> Blocks.NETHER_WART_BLOCK, 5, 6, 3, 3),
		WARPED(() -> Blocks.WARPED_STEM, () -> Blocks.WARPED_WART_BLOCK, 5, 6, 3, 3),
		RED_MUSHROOM(() -> Blocks.MUSHROOM_STEM, () -> Blocks.RED_MUSHROOM_BLOCK, 5, 2, 2, 3),
		BROWN_MUSHROOM(() -> Blocks.MUSHROOM_STEM, () -> Blocks.BROWN_MUSHROOM_BLOCK, 5, 2, 3, 1);

		final Supplier<Block> log, leaves;
		final int trunkMin, trunkRange, radius, crown;

		Kind(Supplier<Block> log, Supplier<Block> leaves, int trunkMin, int trunkRange, int radius, int crown) {
			this.log = log;
			this.leaves = leaves;
			this.trunkMin = trunkMin;
			this.trunkRange = trunkRange;
			this.radius = radius;
			this.crown = crown;
		}
	}

	/**
	 * @param density trees per column, roughly as the game's decoration grows them
	 * @param other a second kind among them, this share of the trees
	 * @param snowy whether the crowns are snowed over
	 */
	private record Planting(double density, Kind main, @Nullable Kind other, double share, boolean snowy) {
	}

	private static final Map<PlanetBiome, Planting> PLANTINGS = new EnumMap<>(PlanetBiome.class);

	static {
		PLANTINGS.put(PlanetBiome.FOREST, new Planting(0.04, Kind.OAK, Kind.BIRCH, 0.2, false));
		PLANTINGS.put(PlanetBiome.FLOWER_FOREST, new Planting(0.03, Kind.OAK, Kind.BIRCH, 0.1, false));
		PLANTINGS.put(PlanetBiome.BIRCH_FOREST, new Planting(0.04, Kind.BIRCH, null, 0, false));
		PLANTINGS.put(PlanetBiome.DARK_FOREST, new Planting(0.06, Kind.DARK_OAK, Kind.OAK, 0.15, false));
		PLANTINGS.put(PlanetBiome.TAIGA, new Planting(0.035, Kind.SPRUCE, null, 0, false));
		PLANTINGS.put(PlanetBiome.OLD_GROWTH_SPRUCE_TAIGA, new Planting(0.045, Kind.SPRUCE, null, 0, false));
		PLANTINGS.put(PlanetBiome.SNOWY_TAIGA, new Planting(0.03, Kind.SPRUCE, null, 0, true));
		PLANTINGS.put(PlanetBiome.SNOWY_PLAINS, new Planting(0.0015, Kind.SPRUCE, null, 0, true));
		PLANTINGS.put(PlanetBiome.GROVE, new Planting(0.02, Kind.SPRUCE, null, 0, true));
		PLANTINGS.put(PlanetBiome.MEADOW, new Planting(0.002, Kind.OAK, Kind.BIRCH, 0.5, false));
		PLANTINGS.put(PlanetBiome.WINDSWEPT_HILLS, new Planting(0.008, Kind.SPRUCE, Kind.OAK, 0.4, false));
		PLANTINGS.put(PlanetBiome.PLAINS, new Planting(0.002, Kind.OAK, null, 0, false));
		PLANTINGS.put(PlanetBiome.SUNFLOWER_PLAINS, new Planting(0.002, Kind.OAK, null, 0, false));
		PLANTINGS.put(PlanetBiome.SAVANNA, new Planting(0.006, Kind.ACACIA, Kind.OAK, 0.2, false));
		PLANTINGS.put(PlanetBiome.SPARSE_JUNGLE, new Planting(0.015, Kind.JUNGLE, Kind.OAK, 0.5, false));
		PLANTINGS.put(PlanetBiome.JUNGLE, new Planting(0.08, Kind.JUNGLE, Kind.OAK, 0.4, false));
		PLANTINGS.put(PlanetBiome.SWAMP, new Planting(0.01, Kind.OAK, null, 0, false));
		PLANTINGS.put(PlanetBiome.OLD_GROWTH_BIRCH_FOREST, new Planting(0.045, Kind.BIRCH, null, 0, false));
		PLANTINGS.put(PlanetBiome.OLD_GROWTH_PINE_TAIGA, new Planting(0.045, Kind.SPRUCE, null, 0, false));
		PLANTINGS.put(PlanetBiome.WINDSWEPT_FOREST, new Planting(0.03, Kind.SPRUCE, Kind.OAK, 0.4, false));
		PLANTINGS.put(PlanetBiome.DAPPLED_FOREST, new Planting(0.04, Kind.OAK, Kind.BIRCH, 0.3, false));
		PLANTINGS.put(PlanetBiome.PALE_GARDEN, new Planting(0.06, Kind.DARK_OAK, null, 0, false));
		PLANTINGS.put(PlanetBiome.BAMBOO_JUNGLE, new Planting(0.03, Kind.JUNGLE, Kind.OAK, 0.3, false));
		PLANTINGS.put(PlanetBiome.SAVANNA_PLATEAU, new Planting(0.006, Kind.ACACIA, Kind.OAK, 0.2, false));
		PLANTINGS.put(PlanetBiome.WINDSWEPT_SAVANNA, new Planting(0.004, Kind.ACACIA, null, 0, false));
		PLANTINGS.put(PlanetBiome.WOODED_BADLANDS, new Planting(0.01, Kind.OAK, null, 0, false));
		PLANTINGS.put(PlanetBiome.MANGROVE_SWAMP, new Planting(0.03, Kind.OAK, null, 0, false));
		PLANTINGS.put(PlanetBiome.FUNGAL_FOREST, new Planting(0.04, Kind.CRIMSON, Kind.WARPED, 0.45, false));
		PLANTINGS.put(PlanetBiome.MUSHROOM_FIELDS, new Planting(0.004, Kind.RED_MUSHROOM, Kind.BROWN_MUSHROOM, 0.5, false));
	}

	/**
	 * A tree's crown over a column: of what kind, how many blocks over the ground its top is, and whether
	 * the column is the tree's trunk.
	 */
	record Crown(Kind kind, int height, boolean trunk, boolean snowy) {
		/** The crown's lowest and highest blocks over the ground's top, from 0: the trunk runs up to the first. */
		int bottom() {
			return height - kind.crown;
		}
	}

	private FarTrees() {
	}

	/** Whether trees grow in this biome at all. */
	static boolean grows(PlanetBiome biome) {
		return PLANTINGS.containsKey(biome);
	}

	/**
	 * The crown over a column of a face (the highest if several), or null for none. The column's own
	 * biome decides how many trees there are round it and what kind.
	 */
	static @Nullable Crown crownAt(long seed, CubeFace face, int lx, int lz, PlanetBiome biome) {
		Planting planting = PLANTINGS.get(biome);

		if (planting == null) {
			return null;
		}

		double taken = Math.min(1, planting.density() * GRID * GRID);
		Crown best = null;

		for (int gx = Math.floorDiv(lx - REACH, GRID); gx <= Math.floorDiv(lx + REACH, GRID); gx++) {
			for (int gz = Math.floorDiv(lz - REACH, GRID); gz <= Math.floorDiv(lz + REACH, GRID); gz++) {
				if (PlanetUnderground.unit(PlanetUnderground.hash(seed + 0x7EE5, gx, face.ordinal(), gz)) >= taken) {
					continue;
				}

				long spot = PlanetUnderground.hash(seed + 0x7EE6, gx, face.ordinal(), gz);
				int x = gx * GRID + (int) (spot & 3), z = gz * GRID + (int) (spot >>> 2 & 3);
				Kind kind = planting.other() != null && PlanetUnderground.unit(PlanetUnderground.hash(seed + 0x7EE7, gx, face.ordinal(), gz)) < planting.share()
						? planting.other() : planting.main();
				int dx = Math.abs(lx - x), dz = Math.abs(lz - z);

				if (dx > kind.radius || dz > kind.radius || dx == kind.radius && dz == kind.radius) {
					continue;
				}

				int height = kind.trunkMin + (int) Math.floorMod(spot >>> 4, kind.trunkRange);
				boolean trunk = dx == 0 && dz == 0;

				if (best == null || trunk || !best.trunk() && height > best.height()) {
					best = new Crown(kind, height, trunk, planting.snowy());
				}
			}
		}

		return best;
	}
}
