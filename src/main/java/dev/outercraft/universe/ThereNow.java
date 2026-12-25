package dev.outercraft.universe;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

/**
 * Whether blocks can be looked at without waiting for them. The game's own {@code isLoaded} does not say so on the server: a chunk
 * counts as loaded there from when it is asked for, and looking at one that is still being made has the server stand still until it
 * is, which took seconds where many were (looking for a sealed room round someone who had just come to a world; until 2026-12-25).
 */
public final class ThereNow {
	private ThereNow() {
	}

	public static boolean is(Level level, BlockPos pos) {
		return is(level, pos.getX(), pos.getZ());
	}

	public static boolean is(Level level, int x, int z) {
		return level.getChunkSource().getChunkNow(x >> 4, z >> 4) != null;
	}
}
