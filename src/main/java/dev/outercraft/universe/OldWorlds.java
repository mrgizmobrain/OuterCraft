package dev.outercraft.universe;

import java.util.Set;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.Heightmap;

import dev.outercraft.math.CubeFace;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * Worlds made before Phase 7c.4, laid out in four quarters round (0, 0) ({@link UniverseChunkGenerator#LAYOUT_QUARTERS}).
 * Since then the whole galaxy is the whole world and everything is somewhere else ({@link PlotLayout}); only new worlds
 * get it right (chosen on 2026-12-15: "New worlds only"). An old world still opens: each player joining it is told, and
 * one who is nowhere now (most old places are out between the stars now) is moved to home's planet.
 */
public final class OldWorlds {
	private OldWorlds() {
	}

	/** Whether a level's world was made before the whole galaxy was the whole world. */
	public static boolean isOld(ServerLevel level) {
		return level.getChunkSource().getGenerator() instanceof UniverseChunkGenerator generator && generator.layout() < UniverseChunkGenerator.LAYOUT_GALAXY;
	}

	/** Tells a player joining an old world so, and moves them to home's planet if they are nowhere now. */
	public static void joined(ServerPlayer player) {
		if (!UniverseDimension.is(player.level()) || !(player.level() instanceof ServerLevel level) || !isOld(level)) {
			return;
		}

		player.sendSystemMessage(Component.literal("This world was made before OuterCraft's galaxy filled the whole world: everything is laid out "
				+ "somewhere else now, and what was built before is left where it was. Start a new world to play it as it is meant to be."));
		Universe home = UniverseDimension.of(level);

		if (home == null || home.frameAt(player.getX(), player.getY(), player.getZ()) != null) {
			return;
		}

		PlotLayout.Geometry geometry = home.geometry();
		int x = geometry.originX(0, CubeFace.POS_Y), z = geometry.originZ(0);
		int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
		player.teleportTo(level, x + 0.5, y + 1, z + 0.5, Set.of(), player.getYRot(), player.getXRot(), true);
	}
}
