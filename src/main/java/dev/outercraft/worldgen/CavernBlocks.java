package dev.outercraft.worldgen;

import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CaveVines;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What is in a frozen or a hollow world's caverns (see {@link FrozenCaverns}): their lakes and buried sea, grass and moss, lights
 * in the ceiling and vines hanging from it. Functions of the {@link GroundColumn} they are in.
 */
final class CavernBlocks {
	/** The few flowers of the caverns. */
	private static final BlockState[] FLOWERS = {
			Blocks.BLUE_ORCHID.defaultBlockState(), Blocks.ALLIUM.defaultBlockState(), Blocks.LILY_OF_THE_VALLEY.defaultBlockState()};
	/** Longest a cavern's vines hang, and how far above the floor they stop. */
	private static final int LONGEST_VINE = 8, VINE_CLEARANCE = 3;

	private CavernBlocks() {
	}

	/** What a frozen or a hollow world's caverns have at a cell under its ground, or null for rock like any other. */
	static @Nullable BlockState at(GroundColumn column, Vector3i b, int ly, int depth, int blockX, int blockZ, boolean underWater, GroundColumn.Surface surface) {
		FrozenCaverns.Cell cell = column.caverns() == null ? null : column.caverns().at(b.x + 0.5, b.y + 0.5, b.z + 0.5, column.ux(), column.uy(), column.uz(), ly, depth);
		return cell == null ? null : cell(column, cell, column.caverns(), b, ly, depth, blockX, blockZ, surface.cavesAllowed(), underWater);
	}

	/**
	 * One cell of a frozen world's caverns (see {@link FrozenCaverns}), or null where it is plain
	 * rock after all (the ceiling, but for its lights).
	 */
	private static @Nullable BlockState cell(GroundColumn column, FrozenCaverns.Cell cell, FrozenCaverns caverns, Vector3i b, int ly, int depth, int blockX, int blockZ, boolean caves,
			boolean underWater) {
		long seed = column.body().seed() ^ 0xCA7E_2A11L;

		return switch (cell) {
			case WATER -> Blocks.WATER.defaultBlockState();
			case ON_FLOOR -> plant(b, seed);
			case OPEN -> vine(column, caverns, b, ly, depth, blockX, blockZ, seed, caves, underWater);
			// Grass and moss in wide patches.
			case FLOOR -> PlanetUnderground.unit(PlanetUnderground.hash(seed + 1, b.x >> 3, b.y >> 3, b.z >> 3)) < 0.5
					? Blocks.MOSS_BLOCK.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
			case LAKE_BED -> caverns.seaToward(b.x + 0.5, b.y + 0.5, b.z + 0.5) > 0.5 ? seaBed(b, seed)
					: PlanetUnderground.unit(PlanetUnderground.hash(seed + 2, b.x, b.y, b.z)) < 0.6 ? Blocks.CLAY.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
			// Warm lights in the ceiling, in clumps: on a hollow world more of them, froglights among them, to light its great caverns.
			// None where a cave cuts through the ceiling, which left them floating (reported on 2026-12-22): the cave is cut there.
			case CEILING -> caves && column.underground().isCave(b.x, b.y, b.z, depth, ly, underWater) ? null : ceilingLight(caverns, b.x, b.y, b.z, seed);
		};
	}

	/** A cavern ceiling's light at a body cell, or null for plain rock. */
	private static @Nullable BlockState ceilingLight(FrozenCaverns caverns, int bx, int by, int bz, long seed) {
		return ceilingLight(caverns.hollow(), PlanetUnderground.unit(PlanetUnderground.hash(seed + 3, bx >> 1, by >> 1, bz >> 1)));
	}

	/** A cavern ceiling's light for a roll of its clump, or null for plain rock. */
	private static @Nullable BlockState ceilingLight(boolean hollow, double roll) {
		if (!hollow) {
			return roll < 0.06 ? Blocks.SHROOMLIGHT.defaultBlockState() : null;
		}

		return roll < 0.07 ? Blocks.SHROOMLIGHT.defaultBlockState() : roll < 0.095 ? Blocks.OCHRE_FROGLIGHT.defaultBlockState()
				: roll < 0.12 ? Blocks.VERDANT_FROGLIGHT.defaultBlockState() : roll < 0.14 ? Blocks.PEARLESCENT_FROGLIGHT.defaultBlockState() : null;
	}

	/** The buried sea's floor: sand, with patches of gravel and clay. */
	static BlockState seaBed(Vector3i b, long seed) {
		double patch = PlanetUnderground.unit(PlanetUnderground.hash(seed + 5, b.x >> 2, b.y >> 2, b.z >> 2));
		return patch < 0.18 ? Blocks.GRAVEL.defaultBlockState() : patch < 0.32 ? Blocks.CLAY.defaultBlockState() : Blocks.SAND.defaultBlockState();
	}

	/** What grows on a cavern's floor: grass, ferns, moss, azaleas, a few flowers, or nothing. */
	private static BlockState plant(Vector3i b, long seed) {
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(seed + 4, b.x, b.y, b.z));
		return roll < 0.22 ? Blocks.SHORT_GRASS.defaultBlockState() : roll < 0.3 ? Blocks.FERN.defaultBlockState()
				: roll < 0.36 ? Blocks.MOSS_CARPET.defaultBlockState() : roll < 0.4 ? Blocks.AZALEA.defaultBlockState()
				: roll < 0.43 ? Blocks.FLOWERING_AZALEA.defaultBlockState() : roll < 0.45 ? FLOWERS[(int) (roll * 1000) % FLOWERS.length]
				: GroundBlocks.CAVE_AIR;
	}

	/** Whether a block column of a cavern has a glow berry vine hanging under its ceiling (if there is room for one). */
	private static boolean vineHangs(GroundColumn column, FrozenCaverns caverns, int blockX, int blockZ) {
		return PlanetUnderground.unit(PlanetUnderground.hash((column.body().seed() ^ 0xCA7E_2A11L) + 5, blockX, 0, blockZ)) < (caverns.hollow() ? 0.1 : 0.06);
	}

	/**
	 * A cavern's open air, or one cell of a glow berry vine hanging from its ceiling. Vines hang
	 * straight down a face's block column, so they are chosen by the column.
	 */
	private static BlockState vine(GroundColumn column, FrozenCaverns caverns, Vector3i b, int ly, int depth, int blockX, int blockZ, long seed, boolean caves, boolean underWater) {
		long vine = PlanetUnderground.hash(seed + 5, blockX, 0, blockZ);

		if (!vineHangs(column, caverns, blockX, blockZ)) {
			return GroundBlocks.CAVE_AIR;
		}

		int length = 1 + (int) (((caverns.hollow() ? 2 : 1) * LONGEST_VINE - 1) * PlanetUnderground.unit(vine * 3 + 1));
		double x = b.x + 0.5, y = b.y + 0.5, z = b.z + 0.5;
		// How far below the ceiling this cell is.
		int down = caverns.openAbove(x, y, z, column.ux(), column.uy(), column.uz(), ly, depth, length);

		if (down >= length) {
			return GroundBlocks.CAVE_AIR;
		}

		int clear = caverns.openBelow(x, y, z, column.ux(), column.uy(), column.uz(), ly, depth, VINE_CLEARANCE + 1);

		if (clear < VINE_CLEARANCE) {
			return GroundBlocks.CAVE_AIR;
		}

		// None where a cave cuts away the rock it would hang from, which left vines floating (reported on 2026-12-21).
		int up = down + 1, cx = b.x + up * column.ux(), cy = b.y + up * column.uy(), cz = b.z + up * column.uz();

		if (caves && column.underground().isCave(cx, cy, cz, depth - up, ly + up, underWater)) {
			return GroundBlocks.CAVE_AIR;
		}

		boolean berries = PlanetUnderground.unit(PlanetUnderground.hash(seed + 6, b.x, b.y, b.z)) < 0.35;
		// The lowest cell of a vine is its growing tip.
		BlockState state = down == length - 1 || clear == VINE_CLEARANCE ? Blocks.CAVE_VINES.defaultBlockState() : Blocks.CAVE_VINES_PLANT.defaultBlockState();
		return state.setValue(CaveVines.BERRIES, berries);
	}
}
