package dev.outercraft.lod;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.SegmentableBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import dev.outercraft.math.CubeFace;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetUnderground;

/**
 * Grass, flowers and the like for the far ground where nobody has looked at the real chunks yet, from the seed alone: as much of it
 * as the game grows in each biome, and of the same kinds (by a count of real chunks, 2026-12-25), but not where the game grows it.
 * What really stands there takes its place as the server comes to look (see {@link RealGround}).
 */
final class FarPlants {
	/** It grows in clumps, with bare ground between: so many blocks from one to the next, by a noise between 0 and 1 that is bare below this and thicker the higher. */
	private static final int CLUMP = 7;
	private static final double BARE = 0.2, THICK = 3.2;
	/** A meadow's flowers are of one kind over so many blocks. */
	private static final int FLOWERBED = 12;

	/**
	 * What grows in a biome.
	 *
	 * @param share how much of the ground that carries it, it grows on
	 * @param upTo each kind's share of that, added to those of the kinds before it (1 at the last)
	 */
	private record Growth(double share, double[] upTo, Kind[] kinds) {
	}

	/** One of the plants that grow in a biome, with how much of the growth it is, by all the ways it lies or the flowers it is ({@code bed}: one of them over a whole flowerbed), as a summary has them. */
	private record Kind(int part, int[] ways, boolean bed) {
	}

	/** What a dry biome's plants grow on. */
	private static final Set<Block> DRY = Stream.concat(Stream.of(Blocks.SAND, Blocks.RED_SAND, Blocks.TERRACOTTA), Arrays.stream(DyeColor.values()).map(Blocks.DYED_TERRACOTTA::pick))
			.collect(Collectors.toUnmodifiableSet());

	private static final @Nullable Growth[] BY_BIOME = new Growth[PlanetBiome.values().length];
	private static final Growth ON_CRIMSON = growth(0.35, of(Blocks.CRIMSON_ROOTS, 85), of(Blocks.CRIMSON_FUNGUS, 13), of(Blocks.WARPED_FUNGUS, 2)),
			ON_WARPED = growth(0.35, of(Blocks.WARPED_ROOTS, 60), of(Blocks.NETHER_SPROUTS, 28), of(Blocks.WARPED_FUNGUS, 10), of(Blocks.CRIMSON_FUNGUS, 2));

	static {
		in(growth(0.27, of(Blocks.SHORT_GRASS, 88), of(Blocks.TALL_GRASS, 4), of(Blocks.BUSH, 2), bed(6, Blocks.DANDELION, Blocks.POPPY, Blocks.AZURE_BLUET, Blocks.OXEYE_DAISY, Blocks.CORNFLOWER)),
				PlanetBiome.PLAINS);
		in(growth(0.27, of(Blocks.SHORT_GRASS, 82), of(Blocks.SUNFLOWER, 8), of(Blocks.TALL_GRASS, 7), bed(3, Blocks.DANDELION, Blocks.OXEYE_DAISY, Blocks.CORNFLOWER)), PlanetBiome.SUNFLOWER_PLAINS);
		in(growth(0.27, of(Blocks.SHORT_GRASS, 46), of(Blocks.WILDFLOWERS, 21), of(Blocks.TALL_GRASS, 5), bed(28, Blocks.DANDELION, Blocks.CORNFLOWER, Blocks.AZURE_BLUET, Blocks.ALLIUM, Blocks.POPPY)),
				PlanetBiome.MEADOW);
		in(growth(0.59, of(Blocks.PINK_PETALS, 65), of(Blocks.SHORT_GRASS, 28), of(Blocks.LEAF_LITTER, 7)), PlanetBiome.CHERRY_GROVE);
		in(growth(0.38, of(Blocks.SHORT_GRASS, 97), of(Blocks.TALL_GRASS, 3)), PlanetBiome.SAVANNA, PlanetBiome.SAVANNA_PLATEAU);
		in(growth(0.2, of(Blocks.SHORT_GRASS, 97), of(Blocks.TALL_GRASS, 3)), PlanetBiome.WINDSWEPT_SAVANNA);
		in(growth(0.5, of(Blocks.LEAF_LITTER, 90), of(Blocks.SHORT_GRASS, 9), of(Blocks.BUSH, 1)), PlanetBiome.FOREST, PlanetBiome.DARK_FOREST);
		in(growth(0.33, of(Blocks.LEAF_LITTER, 81), of(Blocks.SHORT_GRASS, 14), of(Blocks.BROWN_MUSHROOM, 4), of(Blocks.RED_SHRUB, 1)), PlanetBiome.DAPPLED_FOREST);
		in(growth(0.2, of(Blocks.WILDFLOWERS, 33), of(Blocks.LEAF_LITTER, 30), of(Blocks.SHORT_GRASS, 33), of(Blocks.BUSH, 2), of(Blocks.LILY_OF_THE_VALLEY, 2)), PlanetBiome.BIRCH_FOREST,
				PlanetBiome.OLD_GROWTH_BIRCH_FOREST);
		in(growth(0.13, of(Blocks.SHORT_GRASS, 42), bed(58, Blocks.LILY_OF_THE_VALLEY, Blocks.AZURE_BLUET, Blocks.ALLIUM, Blocks.RED_TULIP, Blocks.CORNFLOWER)), PlanetBiome.FLOWER_FOREST);
		in(growth(0.06, of(Blocks.FERN, 38), of(Blocks.LEAF_LITTER, 30), of(Blocks.SHORT_GRASS, 20), of(Blocks.LARGE_FERN, 9), of(Blocks.BROWN_MUSHROOM, 3)), PlanetBiome.TAIGA);
		in(growth(0.2, of(Blocks.FERN, 58), of(Blocks.SHORT_GRASS, 18), of(Blocks.BROWN_MUSHROOM, 12), of(Blocks.LARGE_FERN, 7), of(Blocks.LEAF_LITTER, 5)), PlanetBiome.OLD_GROWTH_SPRUCE_TAIGA,
				PlanetBiome.OLD_GROWTH_PINE_TAIGA);
		in(growth(0.035, of(Blocks.FERN, 46), of(Blocks.LARGE_FERN, 28), of(Blocks.SHORT_GRASS, 18), of(Blocks.BROWN_MUSHROOM, 8)), PlanetBiome.SNOWY_TAIGA);
		in(growth(0.02, of(Blocks.SHORT_GRASS, 100)), PlanetBiome.SNOWY_PLAINS);
		in(growth(0.045, of(Blocks.SHORT_GRASS, 72), of(Blocks.LEAF_LITTER, 16), of(Blocks.BUSH, 12)), PlanetBiome.WINDSWEPT_HILLS, PlanetBiome.WINDSWEPT_FOREST, PlanetBiome.WINDSWEPT_GRAVELLY_HILLS);
		in(growth(0.42, of(Blocks.SHORT_GRASS, 74), of(Blocks.FERN, 26)), PlanetBiome.SPARSE_JUNGLE, PlanetBiome.JUNGLE);
		in(growth(0.19, of(Blocks.SHORT_GRASS, 74), of(Blocks.FERN, 26)), PlanetBiome.BAMBOO_JUNGLE);
		in(growth(0.2, of(Blocks.SHORT_GRASS, 52), of(Blocks.BROWN_MUSHROOM, 30), of(Blocks.LEAF_LITTER, 12), of(Blocks.DEAD_BUSH, 3), of(Blocks.BLUE_ORCHID, 3)), PlanetBiome.SWAMP);
		in(growth(0.2, of(Blocks.SHORT_GRASS, 54), of(Blocks.MOSS_CARPET, 42), of(Blocks.FERN, 4)), PlanetBiome.MANGROVE_SWAMP);
		in(growth(0.2, of(Blocks.PALE_MOSS_CARPET, 75), of(Blocks.SHORT_GRASS, 20), of(Blocks.CLOSED_EYEBLOSSOM, 5)), PlanetBiome.PALE_GARDEN);
		in(growth(0.02, of(Blocks.BROWN_MUSHROOM, 75), of(Blocks.RED_MUSHROOM, 25)), PlanetBiome.MUSHROOM_FIELDS, PlanetBiome.FUNGAL_FOREST);
		in(growth(0.04, of(Blocks.SHORT_DRY_GRASS, 40), of(Blocks.TALL_DRY_GRASS, 30), of(Blocks.DEAD_BUSH, 30)), PlanetBiome.DESERT);
		in(growth(0.06, of(Blocks.DEAD_BUSH, 90), of(Blocks.SHORT_DRY_GRASS, 5), of(Blocks.TALL_DRY_GRASS, 5)), PlanetBiome.BADLANDS, PlanetBiome.ERODED_BADLANDS, PlanetBiome.WOODED_BADLANDS);
	}

	private FarPlants() {
	}

	/** What stands on a column's ground, as {@link RealGround#standing} has it; 0 for nothing. */
	static int at(long seed, CubeFace face, int lx, int lz, PlanetBiome biome, BlockState ground) {
		Growth growth = ground.is(Blocks.CRIMSON_NYLIUM) ? ON_CRIMSON : ground.is(Blocks.WARPED_NYLIUM) ? ON_WARPED : carries(ground, biome) ? BY_BIOME[biome.ordinal()] : null;

		if (growth == null) {
			return 0;
		}

		long salted = seed + 0x6EA55 + face.ordinal(), roll = PlanetUnderground.hash(salted, lx, 0, lz);
		double chance = PlanetUnderground.unit(roll) / growth.share;

		// (Most places are bare however thick it grows round them.)
		if (chance >= (1 - BARE) * THICK || chance >= thickness(salted, lx, lz)) {
			return 0;
		}

		double which = PlanetUnderground.unit(roll + 1);
		int k = 0;

		while (which >= growth.upTo[k]) {
			k++;
		}

		Kind kind = growth.kinds[k];
		long way = kind.bed ? PlanetUnderground.hash(salted, Math.floorDiv(lx, FLOWERBED), 1, Math.floorDiv(lz, FLOWERBED)) : roll >>> 8;
		return kind.ways[(int) (way & 0xFFFF) % kind.ways.length];
	}

	/** Whether what grows in a biome grows on this block: in dry ones on sand and terracotta, in the others on grass, podzol and mycelium. */
	private static boolean carries(BlockState ground, PlanetBiome biome) {
		return switch (biome.surface()) {
			case SAND, RED_SAND -> DRY.contains(ground.getBlock());
			default -> ground.hasProperty(BlockStateProperties.SNOWY);
		};
	}

	/** How thick it grows at a place, against the biome's share: 1 on average. */
	private static double thickness(long seed, int x, int z) {
		int i = Math.floorDiv(x, CLUMP), j = Math.floorDiv(z, CLUMP);
		double u = smooth((x - i * CLUMP) / (double) CLUMP), v = smooth((z - j * CLUMP) / (double) CLUMP);
		double near = (1 - u) * value(seed, i, j) + u * value(seed, i + 1, j), far = (1 - u) * value(seed, i, j + 1) + u * value(seed, i + 1, j + 1);
		return Math.max(0, (1 - v) * near + v * far - BARE) * THICK;
	}

	private static double value(long seed, int i, int j) {
		return PlanetUnderground.unit(PlanetUnderground.hash(seed, i, 2, j));
	}

	private static double smooth(double t) {
		return t * t * (3 - 2 * t);
	}

	private static void in(Growth growth, PlanetBiome... biomes) {
		for (PlanetBiome biome : biomes) {
			BY_BIOME[biome.ordinal()] = growth;
		}
	}

	private static Growth growth(double share, Kind... kinds) {
		double all = Arrays.stream(kinds).mapToInt(Kind::part).sum(), sum = 0;
		double[] upTo = new double[kinds.length];

		for (int k = 0; k < kinds.length; k++) {
			sum += kinds[k].part;
			upTo[k] = k == kinds.length - 1 ? 1 : sum / all;
		}

		return new Growth(share, upTo, kinds);
	}

	/** A plant, in all the ways it lies (petals and leaves: how many of them, turned which way). */
	private static Kind of(Block plant, int part) {
		return new Kind(part, plant instanceof SegmentableBlock ? plant.getStateDefinition().getPossibleStates().stream().mapToInt(state -> RealGround.standing(state, 1)).toArray()
				: new int[] {standing(plant)}, false);
	}

	private static Kind bed(int part, Block... flowers) {
		return new Kind(part, Arrays.stream(flowers).mapToInt(FarPlants::standing).toArray(), true);
	}

	private static int standing(Block plant) {
		return RealGround.standing(plant.defaultBlockState(), plant instanceof DoublePlantBlock ? 2 : 1);
	}
}
