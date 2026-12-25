package dev.outercraft.worldgen;

import org.joml.Vector3i;

import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a gas giant is made of (see {@link GiantClouds}): clouds, islands of ice and rock, a sea of lava, and a rocky core. Functions of
 * the {@link GroundColumn} they are in.
 */
final class GiantBlocks {
	/** A gas giant's belts, in bands a few blocks thick: cream, tan, brown and orange, as a real giant's. */
	private static final BlockState[] BELT_BANDS = {
			Blocks.DYED_TERRACOTTA.pick(DyeColor.WHITE).defaultBlockState(), Blocks.SMOOTH_SANDSTONE.defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.WHITE).defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.YELLOW).defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.LIGHT_GRAY).defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState()};
	/** The depth a gas giant's core's caves are found as if at: deep enough for big caverns as well as tunnels. */
	private static final int CORE_CAVE_DEPTH = 100;

	private GiantBlocks() {
	}

	/** A gas giant's cell above its rocky core (see {@link GiantClouds}). */
	static BlockState at(GroundColumn column, Vector3i b, int ly) {
		return switch (column.clouds().at(b.x + 0.5, b.y + 0.5, b.z + 0.5, ly)) {
			case SKY -> GroundBlocks.AIR;
			case CLOUD -> Blocks.POWDER_SNOW.defaultBlockState();
			case LAVA -> Blocks.LAVA.defaultBlockState();
			case ISLAND -> island(column, column.clouds().bandAt(ly, b.x, b.y, b.z), b, ly);
		};
	}

	/**
	 * The rich outer layer of a gas giant's rocky core: caves full of lava, and in the rock round them
	 * veins of raw iron and gold, and plenty of deep ore, in plain rock.
	 */
	static BlockState core(GroundColumn column, Vector3i b, int ly, int blockY) {
		if (column.underground().isCave(b.x, b.y, b.z, CORE_CAVE_DEPTH, ly, false)) {
			return Blocks.LAVA.defaultBlockState();
		}

		GiantClouds.Metal metal = column.clouds().metalAt(b.x, b.y, b.z);

		if (metal != null) {
			return metal == GiantClouds.Metal.RAW_GOLD ? Blocks.RAW_GOLD_BLOCK.defaultBlockState() : Blocks.RAW_IRON_BLOCK.defaultBlockState();
		}

		PlanetUnderground.Ore ore = column.underground().oreAt(b.x, b.y, b.z, GiantClouds.CORE_SHARE);
		return ore != null ? GroundBlocks.ore(ore, true) : column.plainRock(blockY, b);
	}

	/** An island's block, by its band: white ice, the belts' colors in bands, blue ice, or dark rock with embers; or the ore it holds. */
	private static BlockState island(GroundColumn column, GiantClouds.Band band, Vector3i b, int ly) {
		GiantClouds.IslandOre ore = column.clouds().islandOre(band, b.x, b.y, b.z);

		if (ore != null) {
			return switch (ore) {
				case COPPER -> Blocks.COPPER_ORE.defaultBlockState();
				case GOLD -> Blocks.GOLD_ORE.defaultBlockState();
				case REDSTONE -> Blocks.REDSTONE_ORE.defaultBlockState();
				case LAPIS -> Blocks.LAPIS_ORE.defaultBlockState();
				case DIAMOND -> Blocks.DIAMOND_ORE.defaultBlockState();
				case GILDED_BLACKSTONE -> Blocks.GILDED_BLACKSTONE.defaultBlockState();
				case ANCIENT_DEBRIS -> Blocks.ANCIENT_DEBRIS.defaultBlockState();
			};
		}

		double roll = PlanetUnderground.unit(PlanetUnderground.hash(column.body().seed() ^ 0x15_1A_4DL, b.x, b.y, b.z));
		return switch (band) {
			case AMMONIA -> roll < 0.8 ? Blocks.SNOW_BLOCK.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState();
			case BELTS -> BELT_BANDS[Math.floorMod(Math.floorDiv(ly, 3) * 7 + (int) (PlanetUnderground.unit(PlanetUnderground.hash(column.body().seed(), 0, Math.floorDiv(ly, 3), 0)) * 5),
					BELT_BANDS.length)];
			case WATER_ICE -> roll < 0.6 ? Blocks.PACKED_ICE.defaultBlockState() : Blocks.BLUE_ICE.defaultBlockState();
			case DEEP -> roll < 0.5 ? Blocks.BASALT.defaultBlockState() : roll < 0.85 ? Blocks.BLACKSTONE.defaultBlockState() : Blocks.MAGMA_BLOCK.defaultBlockState();
		};
	}
}
