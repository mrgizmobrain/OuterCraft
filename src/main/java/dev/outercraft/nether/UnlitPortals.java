package dev.outercraft.nether;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.universe.UniverseDimension;

/**
 * Frames of obsidian that would light if portals did (see {@code NoNetherPortalsMixin}): whoever is near is told that
 * they stay dark, and where the way is instead. Without a word it looked broken (2026-12-24).
 */
public final class UnlitPortals {
	/** Players this near a frame are told, in blocks. */
	private static final double NEAR = 8;

	private UnlitPortals() {
	}

	/** Someone tried to light the frame round {@code pos}. */
	public static void tell(LevelAccessor level, BlockPos pos) {
		if (!(level instanceof ServerLevel server)) {
			return;
		}

		Component message = Component.translatable(Galaxies.isNether(server) ? "outercraft.portal.unlit.nether"
				: UniverseDimension.is(server) ? "outercraft.portal.unlit" : "outercraft.portal.unlit.elsewhere");

		for (ServerPlayer player : server.players()) {
			if (player.distanceToSqr(Vec3.atCenterOf(pos)) < NEAR * NEAR) {
				player.sendOverlayMessage(message);
			}
		}
	}
}
