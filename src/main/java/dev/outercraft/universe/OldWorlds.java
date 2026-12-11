package dev.outercraft.universe;

import java.util.Set;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerPlayer;

/**
 * Worlds from before Phase 7c.3, where home's star had a square of space like its planets: a player saved there is
 * moved, on joining, to the same place round the star in its sphere between the stars, where its space is now.
 */
public final class OldWorlds {
	private OldWorlds() {
	}

	/** Where a place in home's star's old square is now, or {@code null} if it is not in that square. */
	public static @Nullable Vector3d fromOldStarSpace(Universe home, double x, double y, double z) {
		PlotLayout.Geometry geometry = home.geometry();
		int[] old = geometry.spaceOrigin(0, SystemGenerator.STAR);
		double half = geometry.spacePlotSize() / 2.0;

		if (Math.abs(x - old[0]) >= half || Math.abs(z - old[2]) >= half) {
			return null;
		}

		return Interstellar.of(home).place(0, new Vector3d()).add(x - old[0], y - old[1], z - old[2]);
	}

	/** Moves a joining player out of home's star's old square, if they are in it. */
	public static void joined(ServerPlayer player) {
		if (!UniverseDimension.is(player.level())) {
			return;
		}

		Universe home = UniverseDimension.of(player.level());
		Vector3d now = home == null ? null : fromOldStarSpace(home, player.getX(), player.getY(), player.getZ());

		if (now != null) {
			player.teleportTo(player.level(), now.x, now.y, now.z, Set.of(), player.getYRot(), player.getXRot(), true);
		}
	}
}
