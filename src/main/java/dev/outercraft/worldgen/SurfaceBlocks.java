package dev.outercraft.worldgen;

import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.worldgen.PlanetTerrain.Material;

/**
 * What the ground's top few blocks are, by the biome's surface, how steep it is and what landform it is part of: grass over
 * dirt, banded cliffs, dunes, salt, snow and ice. Functions of the {@link GroundColumn} they are in.
 */
final class SurfaceBlocks {
	/** Badlands' and mesas' cliffs. */
	private static final BlockState[] BADLANDS_BANDS = {
			Blocks.TERRACOTTA.defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.YELLOW).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.WHITE).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState()};
	/** A hothouse's cliffs: bands of red rock. */
	private static final BlockState[] RED_BANDS = {
			Blocks.TERRACOTTA.defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState(),
			Blocks.TERRACOTTA.defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState(), Blocks.RED_SANDSTONE.defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState(), Blocks.GRANITE.defaultBlockState()};
	/** A cold desert's cliffs: dark basalt and tuff between bands of rusty red stone. */
	private static final BlockState[] RUST_BANDS = {
			Blocks.BASALT.defaultBlockState(), Blocks.RED_SANDSTONE.defaultBlockState(), Blocks.TERRACOTTA.defaultBlockState(),
			Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState(), Blocks.TUFF.defaultBlockState(), Blocks.RED_SANDSTONE.defaultBlockState(),
			Blocks.SMOOTH_BASALT.defaultBlockState(), Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState(), Blocks.RED_SANDSTONE.defaultBlockState()};

	/** On an ocean world's deep sea floor, the share of its top two blocks that are nodules of ore. */
	private static final double NODULES = 0.03;
	/** How deep under their tops basalt columns, cracks' ice, atolls' sand and towers' rock go. */
	private static final int COLUMNS_DEEP = 28, CRACKS_DEEP = 6, ATOLLS_DEEP = 5, TOWERS_DEEP = 60;

	private SurfaceBlocks() {
	}

	/** A cell of the ground's top few: of its top, the filler under that, or a shore. */
	static BlockState at(GroundColumn column, PlanetBiome.Surface surface, Material material, boolean steep, int depth, int blockY, Vector3i b, int groundOffset,
			PlanetTerrain.Ground ground) {
		// Phase 8d's landforms: salt plains white (a crust over calcite), the hills in them dark, mesas' walls banded.
		if (ground == PlanetTerrain.Ground.SALT && material != Material.SHORE) {
			return material == Material.TOP && !steep ? Blocks.CONCRETE_POWDER.pick(DyeColor.WHITE).defaultBlockState() : Blocks.CALCITE.defaultBlockState();
		}

		if (ground == PlanetTerrain.Ground.DARK_HILL && material != Material.SHORE) {
			return steep ? Blocks.BASALT.defaultBlockState() : Blocks.TUFF.defaultBlockState();
		}

		if (ground == PlanetTerrain.Ground.MESA && steep && material != Material.SHORE) {
			return BADLANDS_BANDS[Math.floorMod(blockY, BADLANDS_BANDS.length)];
		}

		// A hothouse: the beds of its lava seas are dark rock, and sulfur crusts its shores and vents.
		if (column.sulfur() != null && surface == PlanetBiome.Surface.RED_DUST) {
			if (material == Material.SHORE && groundOffset < PlanetTerrain.SEA_LEVEL_OFFSET) {
				return lavaSeaBed(column, b);
			}

			if (material == Material.TOP || material == Material.SHORE) {
				SulfurCaves.Crust crust = column.sulfur().crust(b.x, b.y, b.z, groundOffset);

				if (crust != null) {
					return crust == SulfurCaves.Crust.SULFUR ? Blocks.SULFUR.defaultBlockState() : Blocks.MAGMA_BLOCK.defaultBlockState();
				}

				if (material == Material.SHORE) {
					return lavaSeaBed(column, b);
				}
			}
		}

		// An ocean world's deep sea floor, with nodules of ore in its top two blocks.
		if (column.world() != null && column.world().oceanWorld() && material == Material.SHORE && depth <= 1 && groundOffset < -PlanetClimate.DEEP_SEA * column.body().terrainAmplitude()) {
			BlockState nodule = nodule(column, b);

			if (nodule != null) {
				return nodule;
			}
		}

		// Cliffs and crags are bare: no soil or snow holds on them.
		if (steep && material != Material.SHORE) {
			return switch (surface) {
				case SAND -> Blocks.SANDSTONE.defaultBlockState();
				case RED_SAND -> BADLANDS_BANDS[Math.floorMod(blockY, BADLANDS_BANDS.length)];
				case RED_DUST -> RED_BANDS[Math.floorMod(blockY, RED_BANDS.length)];
				case RUST -> RUST_BANDS[Math.floorMod(blockY, RUST_BANDS.length)];
				case FROST -> column.frostGround() != null ? GroundBlocks.frost(column.frostGround().cragAt(b.x, b.y, b.z)) : frostRock(column, b);
				case CLOUD -> Blocks.SNOW_BLOCK.defaultBlockState();
				default -> bareRock(column, b);
			};
		}

		return switch (material) {
			case TOP -> switch (surface) {
				case GRASS -> Blocks.GRASS_BLOCK.defaultBlockState();
				case PODZOL -> Blocks.PODZOL.defaultBlockState();
				case SNOW, CLOUD -> Blocks.SNOW_BLOCK.defaultBlockState();
				case SAND -> Blocks.SAND.defaultBlockState();
				case RED_SAND -> Blocks.RED_SAND.defaultBlockState();
				case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
				// Bare rock, strewn with gravel.
				case STONE -> PlanetUnderground.unit(PlanetUnderground.hash(column.body().seed() + 1, b.x, b.y, b.z)) < 0.25
						? Blocks.GRAVEL.defaultBlockState() : Blocks.STONE.defaultBlockState();
				case ROCK -> bareRock(column, b);
				case RED_DUST -> redDust(column, b);
				case RUST -> rust(column, b);
				case FROST -> column.frostGround() != null ? GroundBlocks.frost(column.frostGround().topAt(b.x, b.y, b.z, groundOffset)) : frost(column, b);
				case MYCELIUM -> Blocks.MYCELIUM.defaultBlockState();
				case NYLIUM -> nylium(column, b);
			};
			case FILLER -> switch (surface) {
				case GRASS, PODZOL, SNOW, MYCELIUM -> Blocks.DIRT.defaultBlockState();
				case NYLIUM -> depth <= 2 && nylium(column, b).getBlock() != Blocks.MYCELIUM ? Blocks.NETHERRACK.defaultBlockState() : Blocks.DIRT.defaultBlockState();
				case SAND -> depth <= 2 ? Blocks.SAND.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState();
				case RED_SAND -> BADLANDS_BANDS[Math.floorMod(blockY, BADLANDS_BANDS.length)];
				case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
				case STONE, ROCK -> Blocks.STONE.defaultBlockState();
				case RED_DUST -> depth <= 2 ? Blocks.RED_SAND.defaultBlockState() : Blocks.RED_SANDSTONE.defaultBlockState();
				case RUST -> depth <= 1 ? Blocks.RED_SAND.defaultBlockState() : Blocks.RED_SANDSTONE.defaultBlockState();
				case FROST -> column.frostGround() != null ? GroundBlocks.frost(column.frostGround().underAt(b.x, b.y, b.z, depth))
						: depth <= 1 ? Blocks.SNOW_BLOCK.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState();
				case CLOUD -> Blocks.SNOW_BLOCK.defaultBlockState();
			};
			// The waterline and lake beds.
			default -> switch (surface) {
				case GRAVEL, STONE, ROCK, FROST -> Blocks.GRAVEL.defaultBlockState();
				case RED_SAND, RED_DUST, RUST -> Blocks.RED_SAND.defaultBlockState();
				case CLOUD -> Blocks.SNOW_BLOCK.defaultBlockState();
				default -> Blocks.SAND.defaultBlockState();
			};
		};
	}

	/** What the newer landforms ({@link Landforms}) are made of; null where the ground is as elsewhere (a tower's green top, or deep under them). */
	static @Nullable BlockState formed(GroundColumn column, PlanetTerrain.Ground ground, boolean steep, int depth, Vector3i b) {
		return switch (ground) {
			case BASALT -> depth < COLUMNS_DEEP ? Blocks.BASALT.defaultBlockState() : null;
			case BLUE_ICE -> depth < CRACKS_DEEP ? PlanetUnderground.unit(PlanetUnderground.hash(column.body().seed() + 8, b.x >> 1, b.y >> 1, b.z >> 1)) < 0.7
					? Blocks.BLUE_ICE.defaultBlockState() : Blocks.PACKED_ICE.defaultBlockState() : null;
			case SAND -> depth < ATOLLS_DEEP ? depth < 3 ? Blocks.SAND.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState() : null;
			case LIMESTONE -> (steep || depth > 3) && depth < TOWERS_DEEP ? limestone(column, b) : null;
			default -> null;
		};
	}

	/** The rock of towers standing over wet land: gray and white, moss in its cracks. */
	private static BlockState limestone(GroundColumn column, Vector3i b) {
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(column.body().seed() + 9, b.x >> 1, b.y, b.z >> 1));
		return roll < 0.42 ? Blocks.STONE.defaultBlockState() : roll < 0.66 ? Blocks.CALCITE.defaultBlockState() : roll < 0.8 ? Blocks.TUFF.defaultBlockState()
				: roll < 0.95 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.MOSS_BLOCK.defaultBlockState();
	}

	/** A fungal forest's ground: crimson and warped nylium in wide patches, mycelium between them (where giant mushrooms grow). */
	private static BlockState nylium(GroundColumn column, Vector3i b) {
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(column.body().seed() + 7, b.x >> 3, b.y >> 3, b.z >> 3));
		return roll < 0.42 ? Blocks.CRIMSON_NYLIUM.defaultBlockState() : roll < 0.8 ? Blocks.WARPED_NYLIUM.defaultBlockState() : Blocks.MYCELIUM.defaultBlockState();
	}

	/** Bare mountain rock: stone, with clumps of andesite and a little calcite. */
	private static BlockState bareRock(GroundColumn column, Vector3i b) {
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(column.body().seed() + 2, b.x >> 1, b.y >> 1, b.z >> 1));
		return roll < 0.08 ? Blocks.CALCITE.defaultBlockState() : roll < 0.22 ? Blocks.ANDESITE.defaultBlockState() : Blocks.STONE.defaultBlockState();
	}

	/** A hothouse's ground: red dust, strewn with stones of terracotta and granite. */
	private static BlockState redDust(GroundColumn column, Vector3i b) {
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(column.body().seed() + 3, b.x, b.y, b.z));
		return roll < 0.06 ? Blocks.TERRACOTTA.defaultBlockState() : roll < 0.09 ? Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState()
				: roll < 0.12 ? Blocks.GRANITE.defaultBlockState() : Blocks.RED_SAND.defaultBlockState();
	}

	/** A cold desert's ground: rusty red sand, with a few patches of gravel and dark rock and terracotta, in clumps. */
	private static BlockState rust(GroundColumn column, Vector3i b) {
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(column.body().seed() + 7, b.x >> 1, b.y >> 1, b.z >> 1));
		return roll < 0.05 ? Blocks.GRAVEL.defaultBlockState() : roll < 0.08 ? Blocks.BASALT.defaultBlockState()
				: roll < 0.1 ? Blocks.TERRACOTTA.defaultBlockState() : Blocks.RED_SAND.defaultBlockState();
	}

	/**
	 * On an ocean world's deep sea floor, a nodule of ore now and then among its sand and gravel, as
	 * metal-rich nodules lie strewn over real abyssal plains; else null.
	 */
	private static @Nullable BlockState nodule(GroundColumn column, Vector3i b) {
		long h = PlanetUnderground.hash(column.body().seed() ^ 0x0D_0E5L, b.x, b.y, b.z);

		if (PlanetUnderground.unit(h) >= NODULES) {
			return null;
		}

		double kind = PlanetUnderground.unit(h * 31 + 7);
		return kind < 0.32 ? Blocks.IRON_ORE.defaultBlockState() : kind < 0.57 ? Blocks.COPPER_ORE.defaultBlockState()
				: kind < 0.72 ? Blocks.GOLD_ORE.defaultBlockState() : kind < 0.84 ? Blocks.LAPIS_ORE.defaultBlockState()
				: kind < 0.95 ? Blocks.REDSTONE_ORE.defaultBlockState() : Blocks.DIAMOND_ORE.defaultBlockState();
	}

	/** The bed and bare shores of a hothouse's lava seas: basalt and blackstone, with magma glowing through. */
	private static BlockState lavaSeaBed(GroundColumn column, Vector3i b) {
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(column.body().seed() + 6, b.x, b.y, b.z));
		return roll < 0.5 ? Blocks.BASALT.defaultBlockState() : roll < 0.85 ? Blocks.BLACKSTONE.defaultBlockState() : Blocks.MAGMA_BLOCK.defaultBlockState();
	}

	/** A frozen world's ground: snow, scoured down to packed and blue ice in patches. */
	private static BlockState frost(GroundColumn column, Vector3i b) {
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(column.body().seed() + 4, b.x >> 1, b.y >> 1, b.z >> 1));
		return roll < 0.16 ? Blocks.PACKED_ICE.defaultBlockState() : roll < 0.21 ? Blocks.BLUE_ICE.defaultBlockState() : Blocks.SNOW_BLOCK.defaultBlockState();
	}

	/** A frozen world's crags: packed ice over bare rock. */
	private static BlockState frostRock(GroundColumn column, Vector3i b) {
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(column.body().seed() + 5, b.x >> 1, b.y >> 1, b.z >> 1));
		return roll < 0.45 ? Blocks.PACKED_ICE.defaultBlockState() : bareRock(column, b);
	}
}
