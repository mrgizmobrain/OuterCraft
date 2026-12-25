package dev.outercraft.worldgen;

import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** The game's blocks for what planets, moons and asteroids are made of, as the classes that lay them out name them. */
public final class GroundBlocks {
	static final BlockState AIR = Blocks.AIR.defaultBlockState();
	static final BlockState CAVE_AIR = Blocks.CAVE_AIR.defaultBlockState();

	private GroundBlocks() {
	}

	static BlockState ore(PlanetUnderground.Ore ore, boolean deep) {
		return switch (ore) {
			case COAL -> deep ? Blocks.DEEPSLATE_COAL_ORE.defaultBlockState() : Blocks.COAL_ORE.defaultBlockState();
			case COPPER -> deep ? Blocks.DEEPSLATE_COPPER_ORE.defaultBlockState() : Blocks.COPPER_ORE.defaultBlockState();
			case IRON -> deep ? Blocks.DEEPSLATE_IRON_ORE.defaultBlockState() : Blocks.IRON_ORE.defaultBlockState();
			case LAPIS -> deep ? Blocks.DEEPSLATE_LAPIS_ORE.defaultBlockState() : Blocks.LAPIS_ORE.defaultBlockState();
			case GOLD -> deep ? Blocks.DEEPSLATE_GOLD_ORE.defaultBlockState() : Blocks.GOLD_ORE.defaultBlockState();
			case REDSTONE -> deep ? Blocks.DEEPSLATE_REDSTONE_ORE.defaultBlockState() : Blocks.REDSTONE_ORE.defaultBlockState();
			case DIAMOND -> deep ? Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState() : Blocks.DIAMOND_ORE.defaultBlockState();
			case ANCIENT_DEBRIS -> Blocks.ANCIENT_DEBRIS.defaultBlockState();
		};
	}

	/** What a cave cell holds: the game's cave air, an ocean world's flooding water, or the deepest caves' lava. */
	static BlockState cave(PlanetUnderground.Fill fill) {
		return switch (fill) {
			case AIR -> CAVE_AIR;
			case WATER -> Blocks.WATER.defaultBlockState();
			case LAVA -> Blocks.LAVA.defaultBlockState();
		};
	}

	/** A frozen world's ground, where it is not snow (see {@link FrostGround}). */
	static BlockState frost(FrostGround.Block block) {
		return switch (block) {
			case SNOW -> Blocks.SNOW_BLOCK.defaultBlockState();
			case PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState();
			case BLUE_ICE -> Blocks.BLUE_ICE.defaultBlockState();
			case BROWN -> Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState();
			case RED_BROWN -> Blocks.TERRACOTTA.defaultBlockState();
			case MUD -> Blocks.PACKED_MUD.defaultBlockState();
			case BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
			case SMOOTH_BASALT -> Blocks.SMOOTH_BASALT.defaultBlockState();
			case TUFF -> Blocks.TUFF.defaultBlockState();
			case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
			case STONE -> Blocks.STONE.defaultBlockState();
			case ANDESITE -> Blocks.ANDESITE.defaultBlockState();
			case CALCITE -> Blocks.CALCITE.defaultBlockState();
		};
	}

	/** A moon's crust, or a scorched world's (see {@link MoonGround}). */
	static BlockState moon(MoonGround.Block block) {
		return switch (block) {
			case STONE -> Blocks.STONE.defaultBlockState();
			case ANDESITE -> Blocks.ANDESITE.defaultBlockState();
			case TUFF -> Blocks.TUFF.defaultBlockState();
			case CALCITE -> Blocks.CALCITE.defaultBlockState();
			case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
			case BASALT -> Blocks.BASALT.defaultBlockState();
			case SMOOTH_BASALT -> Blocks.SMOOTH_BASALT.defaultBlockState();
			case BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
			case MAGMA -> Blocks.MAGMA_BLOCK.defaultBlockState();
			case PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState();
			case COAL_ORE -> Blocks.COAL_ORE.defaultBlockState();
			case IRON_ORE -> Blocks.IRON_ORE.defaultBlockState();
			case COPPER_ORE -> Blocks.COPPER_ORE.defaultBlockState();
			case GOLD_ORE -> Blocks.GOLD_ORE.defaultBlockState();
			case REDSTONE_ORE -> Blocks.REDSTONE_ORE.defaultBlockState();
			case LAPIS_ORE -> Blocks.LAPIS_ORE.defaultBlockState();
			case DIAMOND_ORE -> Blocks.DIAMOND_ORE.defaultBlockState();
			case EMERALD_ORE -> Blocks.EMERALD_ORE.defaultBlockState();
			case AIR -> AIR;
			case SNOW -> Blocks.SNOW_BLOCK.defaultBlockState();
			case BLUE_ICE -> Blocks.BLUE_ICE.defaultBlockState();
			case TERRACOTTA -> Blocks.TERRACOTTA.defaultBlockState();
			case BROWN_TERRACOTTA -> Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN).defaultBlockState();
			case SULFUR -> Blocks.SULFUR.defaultBlockState();
			case CINNABAR -> Blocks.CINNABAR.defaultBlockState();
			case WHITE_TERRACOTTA -> Blocks.DYED_TERRACOTTA.pick(DyeColor.WHITE).defaultBlockState();
			case YELLOW_TERRACOTTA -> Blocks.DYED_TERRACOTTA.pick(DyeColor.YELLOW).defaultBlockState();
			case ORANGE_TERRACOTTA -> Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE).defaultBlockState();
			case RED_TERRACOTTA -> Blocks.DYED_TERRACOTTA.pick(DyeColor.RED).defaultBlockState();
			case RED_SAND -> Blocks.RED_SAND.defaultBlockState();
		};
	}

	/** A volcano's blocks (on volcanic moons and hothouses alike). */
	static BlockState volcano(VolcanoField.Block block) {
		return switch (block) {
			case BASALT -> Blocks.BASALT.defaultBlockState();
			case SMOOTH_BASALT -> Blocks.SMOOTH_BASALT.defaultBlockState();
			case BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
			case MAGMA -> Blocks.MAGMA_BLOCK.defaultBlockState();
			case OBSIDIAN -> Blocks.OBSIDIAN.defaultBlockState();
			case TUFF -> Blocks.TUFF.defaultBlockState();
			case GRAVEL -> Blocks.GRAVEL.defaultBlockState();
			case SULFUR -> Blocks.SULFUR.defaultBlockState();
			case GOLD_ORE -> Blocks.GOLD_ORE.defaultBlockState();
			case ANCIENT_DEBRIS -> Blocks.ANCIENT_DEBRIS.defaultBlockState();
			case LAVA -> Blocks.LAVA.defaultBlockState();
		};
	}

	/** A meteorite's blocks (the same for craters' buried ones and live impacts'). */
	public static BlockState meteorite(Meteorite.Material material) {
		return switch (material) {
			case RAW_IRON_BLOCK -> Blocks.RAW_IRON_BLOCK.defaultBlockState();
			case RAW_COPPER_BLOCK -> Blocks.RAW_COPPER_BLOCK.defaultBlockState();
			case RAW_GOLD_BLOCK -> Blocks.RAW_GOLD_BLOCK.defaultBlockState();
			case IRON_BLOCK -> Blocks.IRON_BLOCK.defaultBlockState();
			case COPPER_BLOCK -> Blocks.COPPER_BLOCK.weathering().unaffected().defaultBlockState();
			case GOLD_BLOCK -> Blocks.GOLD_BLOCK.defaultBlockState();
			case IRON_ORE -> Blocks.IRON_ORE.defaultBlockState();
			case COPPER_ORE -> Blocks.COPPER_ORE.defaultBlockState();
			case GOLD_ORE -> Blocks.GOLD_ORE.defaultBlockState();
			case COAL_ORE -> Blocks.COAL_ORE.defaultBlockState();
			case COAL_BLOCK -> Blocks.COAL_BLOCK.defaultBlockState();
			case MAGMA -> Blocks.MAGMA_BLOCK.defaultBlockState();
			case OBSIDIAN -> Blocks.OBSIDIAN.defaultBlockState();
			case BLACKSTONE -> Blocks.BLACKSTONE.defaultBlockState();
			case DIAMOND_ORE -> Blocks.DIAMOND_ORE.defaultBlockState();
			case DIAMOND_BLOCK -> Blocks.DIAMOND_BLOCK.defaultBlockState();
		};
	}

	/** An asteroid's rock (see {@link AsteroidField}). */
	static BlockState asteroid(AsteroidField.Material material) {
		return switch (material) {
			case STONE -> Blocks.STONE.defaultBlockState();
			case ANDESITE -> Blocks.ANDESITE.defaultBlockState();
			case TUFF -> Blocks.TUFF.defaultBlockState();
			case BASALT -> Blocks.BASALT.defaultBlockState();
			case SMOOTH_BASALT -> Blocks.SMOOTH_BASALT.defaultBlockState();
			case DEEPSLATE -> Blocks.DEEPSLATE.defaultBlockState();
			case PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState();
			case BLUE_ICE -> Blocks.BLUE_ICE.defaultBlockState();
			case CALCITE -> Blocks.CALCITE.defaultBlockState();
			case AMETHYST -> Blocks.AMETHYST_BLOCK.defaultBlockState();
			case BUDDING_AMETHYST -> Blocks.BUDDING_AMETHYST.defaultBlockState();
			case HOLLOW -> AIR;
			case COAL_ORE -> Blocks.COAL_ORE.defaultBlockState();
			case IRON_ORE -> Blocks.IRON_ORE.defaultBlockState();
			case COPPER_ORE -> Blocks.COPPER_ORE.defaultBlockState();
			case GOLD_ORE -> Blocks.GOLD_ORE.defaultBlockState();
			case REDSTONE_ORE -> Blocks.REDSTONE_ORE.defaultBlockState();
			case LAPIS_ORE -> Blocks.LAPIS_ORE.defaultBlockState();
			case DIAMOND_ORE -> Blocks.DIAMOND_ORE.defaultBlockState();
			case DEEPSLATE_COAL_ORE -> Blocks.DEEPSLATE_COAL_ORE.defaultBlockState();
			case DEEPSLATE_IRON_ORE -> Blocks.DEEPSLATE_IRON_ORE.defaultBlockState();
			case DEEPSLATE_COPPER_ORE -> Blocks.DEEPSLATE_COPPER_ORE.defaultBlockState();
			case DEEPSLATE_GOLD_ORE -> Blocks.DEEPSLATE_GOLD_ORE.defaultBlockState();
			case DEEPSLATE_REDSTONE_ORE -> Blocks.DEEPSLATE_REDSTONE_ORE.defaultBlockState();
			case DEEPSLATE_LAPIS_ORE -> Blocks.DEEPSLATE_LAPIS_ORE.defaultBlockState();
			case DEEPSLATE_DIAMOND_ORE -> Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState();
		};
	}

	/** The block a crystal spire is made of. */
	static BlockState crystal(CrystalField.Crystal crystal) {
		return switch (crystal) {
			case AMETHYST -> Blocks.AMETHYST_BLOCK.defaultBlockState();
			case QUARTZ -> Blocks.QUARTZ_BLOCK.defaultBlockState();
			case CALCITE -> Blocks.CALCITE.defaultBlockState();
			case TINTED_GLASS -> Blocks.TINTED_GLASS.defaultBlockState();
		};
	}
}
