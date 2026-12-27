package dev.outercraft.players;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

import dev.outercraft.WorldMemory;

/**
 * Which players have planets drawn as balls (Phase 10). The world is the same for all of them; but what they point at and reach, and
 * how what they throw goes over a planet's edges, follows what they see. Each player's client says it of its own.
 */
public final class RoundPlayers {
	private static final Set<UUID> ROUND = WorldMemory.ofPlayers(ConcurrentHashMap.newKeySet());

	/** On a client: whether its own player has them so, which is all it knows of. */
	public static Predicate<Player> onClient = player -> false;

	private RoundPlayers() {
	}

	/** Whether this is a player who has planets drawn as balls. */
	public static boolean has(@Nullable Entity entity) {
		return entity instanceof Player player && (player.level().isClientSide() ? onClient.test(player) : ROUND.contains(player.getUUID()));
	}

	/** Whether there may be one. */
	public static boolean any(Level level) {
		return level.isClientSide() || !ROUND.isEmpty();
	}

	static void heard(ServerPlayer player, RoundPayload round) {
		if (round.round()) {
			ROUND.add(player.getUUID());
		} else {
			ROUND.remove(player.getUUID());
		}
	}

	/** Has the server listen for it. */
	public static void init() {
		RoundPayload.register(RoundPlayers::heard);
	}
}
