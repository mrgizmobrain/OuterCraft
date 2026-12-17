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
	/** Which galaxy's systems each player's client has been told of (Phase 7f): changing galaxy, it is told that one's home system afresh. */
	private static final Map<UUID, Integer> GALAXY = new ConcurrentHashMap<>();

	private SystemsSent() {
	}

	/** Joined: their client knows only home's system, sent with the join. */
	public static void joined(ServerPlayer player) {
		Set<Integer> sent = ConcurrentHashMap.newKeySet();
		sent.add(0);
		SENT.put(player.getUUID(), sent);
		GALAXY.put(player.getUUID(), dev.outercraft.galaxy.Galaxies.number(player.level()));
	}

	public static void left(ServerPlayer player) {
		SENT.remove(player.getUUID());
		GALAXY.remove(player.getUUID());
	}

	/** A player has changed level (and each tick, in case): come into another galaxy, their client is told of it. */
	public static void changedLevel(ServerPlayer player) {
		int galaxy = dev.outercraft.galaxy.Galaxies.number(player.level());
		Integer before = GALAXY.put(player.getUUID(), galaxy);

		if (before == null || before == galaxy) {
			return;
		}

		Universe home = homeOf(player);

		if (home == null) {
			return;
		}

		Set<Integer> sent = ConcurrentHashMap.newKeySet();
		sent.add(0);
		SENT.put(player.getUUID(), sent);
		net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, new UniversePayload(home));

		if (galaxy == 0) {
			net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, dev.outercraft.environment.Terraforming.everything());
			dev.outercraft.lod.FarGround.everything().forEach(payload -> net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, payload));
		}
	}

	/** The home system of the galaxy a player is in (Phase 7f): what their client is told as they join or come into it. */
	public static @org.jspecify.annotations.Nullable Universe homeOf(ServerPlayer player) {
		int galaxy = dev.outercraft.galaxy.Galaxies.number(player.level());
		net.minecraft.server.level.ServerLevel stars = dev.outercraft.galaxy.GalaxyWorlds.level(player.level().getServer(), galaxy, dev.outercraft.galaxy.Galaxies.Part.UNIVERSE);
		return stars == null || !UniverseDimension.is(stars) ? null : UniverseDimension.universe(stars);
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

		// Come into another galaxy, however (Phase 7f): told its home system, and only of its systems from then on.
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			changedLevel(player);
		}

		for (net.minecraft.server.level.ServerLevel level : server.getAllLevels()) {
			if (UniverseDimension.is(level) && !level.players().isEmpty()) {
				Universe home = UniverseDimension.universe(level);
				Universe.within(home, () -> {
					tick(level, home);
					return null;
				});
			}
		}
	}

	private static void tick(net.minecraft.server.level.ServerLevel level, Universe home) {
		Interstellar map = Interstellar.of(home);
		org.joml.Vector3d at = new org.joml.Vector3d();

		for (ServerPlayer player : level.players()) {
			Frame frame = home.frameAt(player.getX(), player.getY(), player.getZ());

			// Every system near enough to be drawn from where the player is between the stars (Phase 7c.3: from inside a
			// system too, its neighbors): there, or in a system, its star's place.
			if (Interstellar.isIn(player.getX(), player.getY(), player.getZ())) {
				at.set(player.getX(), player.getY(), player.getZ());
			} else if (frame != null && map.reachable(frame.body().system())) {
				map.place(frame.body().system(), at);
			} else {
				continue;
			}

			double reach = Interstellar.TOLD_SPHERES * map.edge();
			map.near(at.x, at.y, at.z, reach, i -> {
				Set<Integer> sent = SENT.get(player.getUUID());

				if (i != 0 && (sent == null || !sent.contains(i)) && map.place(i).distance(at) < reach) {
					Universe system = home.systemFor(i);

					if (system != null) {
						tell(player, system);
					}
				}
			});

			if (frame != null && frame.body().system() != 0) {
				Set<Integer> sent = SENT.get(player.getUUID());

				if (sent == null || !sent.contains(frame.body().system())) {
					tell(player, home.own(frame.body()));
				}
			}
		}
	}
}
