package dev.outercraft.lod;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.WorldLook;

/**
 * The far ground's colors as a world looks (Phase 8e, {@link WorldLook}): its ground's blocks swapped as its chunks are
 * made, its grass, leaves and water tinted as the game's own are near by. So a world looks the same from far off as on
 * its ground.
 */
record LookedPalette(GroundPatch.Palette base, WorldLook look) implements GroundPatch.Palette {
	/** A palette for a world: the base itself if the world looks as the game does. */
	static GroundPatch.Palette of(GroundPatch.Palette base, WorldLook look) {
		return look.natural() ? base : new LookedPalette(base, look);
	}

	@Override
	public int top(BlockState state, PlanetBiome biome) {
		BlockState swapped = look.swap(state);
		return tinted(swapped, base.top(swapped, biome), true);
	}

	@Override
	public int side(BlockState state, PlanetBiome biome) {
		BlockState swapped = look.swap(state);
		return tinted(swapped, base.side(swapped, biome), false);
	}

	@Override
	public int tone(BlockState state, PlanetBiome biome, int realBiome, boolean top) {
		// (A real chunk's block is as it was made: already swapped.)
		BlockState swapped = look.swap(state);
		return tinted(swapped, base.tone(swapped, biome, realBiome, top), top);
	}

	@Override
	public int sprite(BlockState state, boolean top) {
		return base.sprite(look.swap(state), top);
	}

	/** A tone tinted as the world's plants or water are, if the block is one the game tints by its biome. */
	private int tinted(BlockState state, int argb, boolean top) {
		if (look.cloudShare() > 0) {
			return argb & 0xFF000000 | look.cloud(argb) & 0xFFFFFF;
		}

		if (state.is(Blocks.WATER)) {
			return argb & 0xFF000000 | look.water(argb) & 0xFFFFFF;
		}

		boolean plant = top && (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.SHORT_GRASS) || state.is(Blocks.FERN)) || state.is(Blocks.OAK_LEAVES)
				|| state.is(Blocks.JUNGLE_LEAVES) || state.is(Blocks.ACACIA_LEAVES) || state.is(Blocks.DARK_OAK_LEAVES) || state.is(Blocks.MANGROVE_LEAVES)
				|| state.is(Blocks.VINE);
		return plant ? argb & 0xFF000000 | look.plant(argb) & 0xFFFFFF : argb;
	}
}
