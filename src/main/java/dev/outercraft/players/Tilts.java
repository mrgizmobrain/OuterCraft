package dev.outercraft.players;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/**
 * Players' tilts, passed on to the others who can see them. A player's tilt (in space, or easing back to
 * upright on the way down) is worked out by their own client alone, which turns their view by it; so
 * that others see them turned the same way, each client tells the server its player's tilt as it
 * changes, and the server tells the players tracking them, and each newly in sight of them.
 * Server thread only.
 */
public final class Tilts {
	/** Each player's last tilt, by their id, while it is not upright. */
	private static final Map<UUID, TiltPayload> TILTS = new HashMap<>();

	private Tilts() {
	}

	/** A client says its player's tilt. */
	public static void heard(ServerPlayer player, TiltPayload tilt) {
		if (!tilt.valid()) {
			return;
		}

		TiltPayload passed = new TiltPayload(player.getId(), tilt.x(), tilt.y(), tilt.z(), tilt.w());

		if (tilt.upright()) {
			TILTS.remove(player.getUUID());
		} else {
			TILTS.put(player.getUUID(), passed);
		}

		for (ServerPlayer other : PlayerLookup.tracking(player)) {
			if (other != player) {
				ServerPlayNetworking.send(other, passed);
			}
		}
	}

	/**
	 * {@code viewer} has just come to see {@code entity}: if it is a player, they are told its tilt, upright
	 * too, as they may still have one from when they last saw it (it may have come back upright out of
	 * their sight, where they were not told).
	 */
	public static void startedTracking(Entity entity, ServerPlayer viewer) {
		if (entity instanceof ServerPlayer player && player != viewer && ServerPlayNetworking.canSend(viewer, TiltPayload.TYPE)) {
			TiltPayload tilt = TILTS.get(player.getUUID());
			ServerPlayNetworking.send(viewer, tilt == null ? new TiltPayload(player.getId(), 0, 0, 0, 1) : new TiltPayload(player.getId(), tilt.x(), tilt.y(), tilt.z(), tilt.w()));
		}
	}

	/** For tests: says a player's tilt as if their client had (for players with no client, such as stand-ins). */
	public static void set(ServerPlayer player, float x, float y, float z, float w) {
		heard(player, new TiltPayload(-1, x, y, z, w));
	}

	public static void forget(ServerPlayer player) {
		TILTS.remove(player.getUUID());
	}

	public static void forget() {
		TILTS.clear();
	}
}
