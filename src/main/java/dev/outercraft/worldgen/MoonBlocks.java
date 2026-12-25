package dev.outercraft.worldgen;

import org.joml.Vector3i;

import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BubbleColumnBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What the ground of moons and scorched worlds is: craters and buried meteorites, volcanoes, and on icy moons a crust over a hidden
 * ocean (see {@link MoonGround}, {@link IcyMoon}). Functions of the {@link GroundColumn} they are in.
 */
final class MoonBlocks {
	/** Caves come no nearer an icy moon's ocean floor than this many blocks under its highest. */
	private static final int UNDER_OCEAN = 8;

	private MoonBlocks() {
	}

	/**
	 * A cratered body's ground: a buried meteorite where there is one, caves, the crust
	 * {@link MoonGround} says, and below it a moon's deepslate with the usual ores, or a scorched
	 * world's rock as any planet's.
	 */
	static BlockState at(GroundColumn column, Vector3i b, int depth, int ly, int blockX, int blockY, int blockZ, boolean underWater, GroundColumn.Surface surface) {
		MoonGround.Column here = surface.moon();
		VolcanoField volcanoes = column.terrain().volcanoes();

		// A volcanic moon's chambers of magma, under its biggest volcanoes.
		if (volcanoes != null) {
			VolcanoField.Block chamber = volcanoes.chamberAt(b.x, b.y, b.z);

			if (chamber != null) {
				return GroundBlocks.volcano(chamber);
			}
		}

		if (here != null && here.meteorite() != null) {
			CraterField.Crater crater = here.meteorite();
			Meteorite.Material found = Meteorite.at(b.x + 0.5 - here.mx(), b.y + 0.5 - here.my(), b.z + 0.5 - here.mz(), crater.meteorite(), column.moon().meteoriteSeed(crater),
					b.x, b.y, b.z, true);

			if (found != null) {
				return GroundBlocks.meteorite(found);
			}
		}

		if (depth > PlanetUnderground.PLAIN_BELOW) {
			return column.moon().scorched() ? column.plainRock(blockY, b) : Blocks.DEEPSLATE.defaultBlockState();
		}

		// A hollow scorched world's caverns. (Until 2026-12-24 such a world had none, for all that is told of it; saved worlds' stay so.)
		BlockState cavern = column.moon().varied() ? CavernBlocks.at(column, b, ly, depth, blockX, blockZ, underWater, surface) : null;

		if (cavern != null) {
			return cavern;
		}

		// An icy moon: its crust of ice, and under it the hidden ocean, its floor, and the rock below.
		IcyMoon.Column ice = here == null ? null : here.icy();

		if (ice != null && depth >= ice.thickness()) {
			return hiddenOcean(column, column.moon().icyMoon(), b, column.localX(blockX), ly, column.localZ(blockZ), depth, underWater);
		}

		if (ice == null && surface.cavesAllowed() && column.underground().isCave(b.x, b.y, b.z, depth, ly, underWater)) {
			return GroundBlocks.cave(column.underground().fill(ly));
		}

		if (surface.volcano() != null) {
			VolcanoField.Block rock = volcanoes.blockAt(surface.volcano(), b.x, b.y, b.z, depth);

			if (rock != null) {
				return GroundBlocks.volcano(rock);
			}
		}

		// A scorched world's landforms' own ground, but where a crater has been struck in it since.
		if (column.moon().varied() && surface.ground() != PlanetTerrain.Ground.PLAIN && (here == null || here.spot().zone() == CraterField.Zone.PLAIN)) {
			BlockState formed = surface.ground() == PlanetTerrain.Ground.SALT ? depth == 0 ? Blocks.CONCRETE_POWDER.pick(DyeColor.WHITE).defaultBlockState()
					: depth < 4 ? Blocks.CALCITE.defaultBlockState() : null : SurfaceBlocks.formed(column, surface.ground(), false, depth, b);

			if (formed != null) {
				return column.look().swap(formed);
			}
		}

		MoonGround.Block crust = here == null ? null : column.moon().blockAt(here, b.x, b.y, b.z, depth);

		if (crust != null) {
			// (Of its look's blocks: a moon's by the newer rules, whose look is else the usual one, and a scorched world's by them.)
			return column.moon().scorched() && !column.moon().varied() ? GroundBlocks.moon(crust) : column.look().swap(GroundBlocks.moon(crust));
		}

		if (column.moon().scorched()) {
			return column.rock(b, ly, blockY);
		}

		PlanetUnderground.Ore ore = column.underground().oreAt(b.x, b.y, b.z, column.underground().depthShare(ly));
		return ore != null ? GroundBlocks.ore(ore, true) : Blocks.DEEPSLATE.defaultBlockState();
	}

	/**
	 * Under an icy moon's crust (see {@link IcyMoon}): the ocean, bubbles rising from vents, the floor
	 * with its nodules, vents and outcrops, and the moon's deepslate under it, with caves only well below it.
	 */
	private static BlockState hiddenOcean(GroundColumn column, IcyMoon icy, Vector3i b, int lx, int ly, int lz, int depth, boolean underWater) {
		long seed = column.body().seed() ^ 0x1C0_CEA4L;
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(seed, b.x, b.y, b.z));

		return switch (icy.under(column.face(), lx, ly, lz, b.x, b.y, b.z)) {
			case WATER -> Blocks.WATER.defaultBlockState();
			case BUBBLES -> Blocks.BUBBLE_COLUMN.defaultBlockState().setValue(BubbleColumnBlock.DRAG_DOWN, false);
			case FLOOR -> CavernBlocks.seaBed(b, seed);
			case UNDER_FLOOR -> Blocks.GRAVEL.defaultBlockState();
			case NODULE -> icyNodule(roll);
			case CHIMNEY -> roll < 0.45 ? Blocks.BLACKSTONE.defaultBlockState() : roll < 0.8 ? Blocks.BASALT.defaultBlockState() : Blocks.MAGMA_BLOCK.defaultBlockState();
			case CHIMNEY_TOP -> Blocks.SOUL_SAND.defaultBlockState();
			case WARM -> Blocks.MAGMA_BLOCK.defaultBlockState();
			case PRISMARINE -> roll < 0.5 ? Blocks.PRISMARINE.defaultBlockState() : roll < 0.75 ? Blocks.PRISMARINE_BRICKS.defaultBlockState()
					: roll < 0.9 ? Blocks.DARK_PRISMARINE.defaultBlockState() : Blocks.SEA_LANTERN.defaultBlockState();
			case ROCK -> {
				if (ly < icy.highestFloor() - UNDER_OCEAN && column.underground().isCave(b.x, b.y, b.z, depth, ly, underWater)) {
					yield GroundBlocks.cave(column.underground().fill(ly));
				}

				PlanetUnderground.Ore ore = column.underground().oreAt(b.x, b.y, b.z, column.underground().depthShare(ly));
				yield ore != null ? GroundBlocks.ore(ore, true) : Blocks.DEEPSLATE.defaultBlockState();
			}
		};
	}

	/** A nodule of ore on an icy moon's ocean floor. */
	private static BlockState icyNodule(double roll) {
		double kind = roll * 997 % 1;
		return kind < 0.3 ? Blocks.IRON_ORE.defaultBlockState() : kind < 0.55 ? Blocks.COPPER_ORE.defaultBlockState()
				: kind < 0.7 ? Blocks.GOLD_ORE.defaultBlockState() : kind < 0.82 ? Blocks.LAPIS_ORE.defaultBlockState()
				: kind < 0.94 ? Blocks.REDSTONE_ORE.defaultBlockState() : Blocks.DIAMOND_ORE.defaultBlockState();
	}
}
