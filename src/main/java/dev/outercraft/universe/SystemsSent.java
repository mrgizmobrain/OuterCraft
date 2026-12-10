package dev.outercraft.universe;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Which star systems each player's client has been told of (Phase 7b). Home's is sent as they join; another before
 * they arrive in it ({@code /oc go}), or, however they got there (another mod's teleport, the game's own
 * {@code /tp}), as soon as they are seen to be in it, each tick. A client keeps what it was told until it leaves.
 */
public final class SystemsSent {
	private static final Map<UUID, Set<Integer>> SENT = new ConcurrentHashMap<>();

	private SystemsSent() {
	}

	/** Joined: their client knows only home's system, sent with the join. */
	public static void joined(ServerPlayer player) {
		Set<Integer> sent = ConcurrentHashMap.newKeySet();
		sent.add(0);
		SENT.put(player.getUUID(), sent);
	}

	public static void left(ServerPlayer player) {
		SENT.remove(player.getUUID());
	}

	/** Tells a player's client of a system, unless it was told already. */
	public static void tell(ServerPlayer player, Universe system) {
		if (SENT.computeIfAbsent(player.getUUID(), k -> ConcurrentHashMap.newKeySet()).add(system.system())) {
			net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, new UniversePayload(system));
		}
	}

	/** Each tick: tells each player in the universe of the system they are in, if they have not been told of it. */
	public static void tick(MinecraftServer server) {
		if (!UniverseDimension.is(server.overworld())) {
			return;
		}

		Universe home = UniverseDimension.universe(server.overworld());

		for (ServerPlayer player : server.overworld().players()) {
			// Out between the stars, nearing one: told of its system, to be ready to go into it.
			if (Interstellar.isIn(player.getX(), player.getZ())) {
				Interstellar map = Interstellar.of(home);
				int near = map.nearest(player.getX(), player.getY(), player.getZ());

				if (near >= 0 && map.place(near, new org.joml.Vector3d()).distance(player.getX(), player.getY(), player.getZ()) < Interstellar.TOLD_SPHERES * map.edge()) {
					Set<Integer> sent = SENT.get(player.getUUID());
					Universe system = sent != null && sent.contains(near) ? null : home.systemFor(near);

					if (system != null) {
						tell(player, system);
					}
				}

				continue;
			}

			Frame frame = home.frameAt(player.getX(), player.getZ());

			if (frame != null && frame.body().system() != 0) {
				Set<Integer> sent = SENT.get(player.getUUID());

				if (sent == null || !sent.contains(frame.body().system())) {
					tell(player, home.own(frame.body()));
				}
			}
		}
	}
}
