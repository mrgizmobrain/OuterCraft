package dev.outercraft.lod;

import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.WorldLook;

/**
 * The far ground's colors as a world looks (Phase 8e, {@link WorldLook}): its grass, leaves and water tinted as the game's own are
 * near by, so a world looks the same from far off as on its ground. (Its blocks come as its chunks have them, the world's own in
 * place of the usual ones already. Until 2026-12-23 they were swapped here once more, so the gray crust of a scorched world, which
 * its chunks leave as it is, was yellow or black from afar, and so was any stone a player had built with.)
 */
record LookedPalette(GroundPatch.Palette base, WorldLook look, int water) implements GroundPatch.Palette {
	/** A palette for a world: the base itself if the world looks as the game does. */
	static GroundPatch.Palette of(GroundPatch.Palette base, WorldLook look) {
		return look.natural() ? base : new LookedPalette(base, look, base.water());
	}

	@Override
	public int top(BlockState state, PlanetBiome biome) {
		return tinted(state, base.top(state, biome), true);
	}

	@Override
	public int side(BlockState state, PlanetBiome biome) {
		return tinted(state, base.side(state, biome), false);
	}

	@Override
	public int tone(BlockState state, PlanetBiome biome, int realBiome, boolean top) {
		return tone(state, biome, realBiome, top, false);
	}

	@Override
	public int tone(BlockState state, PlanetBiome biome, int realBiome, boolean top, boolean darker) {
		return tinted(state, base.tone(state, biome, realBiome, top, darker), top);
	}

	@Override
	public int sprite(BlockState state, boolean top) {
		return base.sprite(state, top);
	}

	@Override
	public int plant(BlockState state) {
		return base.plant(state);
	}

	/** (As the game's own tints are near by, see PlanetTints: grass and leaves by their biome's, lily pads.) */
	@Override
	public int tint(BlockState state, PlanetBiome biome, int realBiome, boolean darker) {
		int rgb = base.tint(state, biome, realBiome, darker);
		return state.is(Blocks.REDSTONE_WIRE) || state.is(BlockTags.CROPS) || (rgb & 0xFFFFFF) == 0xFFFFFF ? rgb : look.plant(rgb);
	}

	@Override
	public boolean freezes(PlanetBiome biome, int realBiome, int x, int y, int z) {
		return base.freezes(biome, realBiome, x, y, z);
	}

	@Override
	public boolean snows(PlanetBiome biome, int realBiome, int x, int y, int z) {
		return base.snows(biome, realBiome, x, y, z);
	}

	/** A tone tinted as the world's plants or water are, if the block is one the game tints by its biome; or as a gas giant's clouds are, for its deck's. */
	private int tinted(BlockState state, int argb, boolean top) {
		if (state.is(Blocks.POWDER_SNOW)) {
			return argb & 0xFF000000 | look.cloud(argb) & 0xFFFFFF;
		}

		if (state.is(Blocks.WATER)) {
			return argb & 0xFF000000 | look.water(argb, water) & 0xFFFFFF;
		}

		boolean plant = top && (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.FERN)) || state.is(Blocks.OAK_LEAVES)
				|| state.is(Blocks.JUNGLE_LEAVES) || state.is(Blocks.ACACIA_LEAVES) || state.is(Blocks.DARK_OAK_LEAVES) || state.is(Blocks.MANGROVE_LEAVES)
				|| state.is(Blocks.VINE);
		return plant ? argb & 0xFF000000 | look.plant(argb) & 0xFFFFFF : argb;
	}
}
