package dev.outercraft.pack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;

/**
 * Which of a player's engines are firing: their Thruster, forward or in reverse, and their Thruster Pack. The server knows
 * it, as it burns their fuel, and tells every client that sees the player, which gives the engines their noise and the pack
 * its flames ({@code EngineSound}, {@code ThrusterPackLayer}); a player's own client knows its own at once. Until 2026-12-24
 * the server played the firework rocket's launch three times a second instead.
 */
public final class Engines {
	/** A Thruster fired forward; one fired in reverse; a pack pushing; a pack pushing hard (sprinting); a pack lifting its wearer near the ground (see {@link ThrusterPack#hovers}). */
	public static final int THRUSTER = 1, REVERSE = 2, PACK = 4, BOOST = 8, HOVER = 16;
	/** Which way a pack pushes its wearer. */
	public static final int FORWARD = 32, BACK = 64, LEFT = 128, RIGHT = 256, UP = 512, DOWN = 1024;

	/** Kept on the player, and sent to everyone who sees them. */
	private static final AttachmentType<Integer> FIRING = AttachmentRegistry.create(OuterCraft.id("engines"),
			builder -> builder.syncWith(ByteBufCodecs.VAR_INT, AttachmentSyncPredicate.all()));

	/** On the server: what each player has fired this tick. */
	private static final Map<UUID, Integer> THIS_TICK = WorldMemory.ofPlayers(new HashMap<>());

	/** On a client: its own player, what they have fired so far this tick, and what they fired in the last. */
	private static @Nullable UUID own;
	private static int ownThisTick, ownFiring;

	private Engines() {
	}

	/** Loads the class, which registers what is sent. */
	public static void init() {
	}

	/** The engines an entity is firing, as far as this side knows. */
	public static int firing(Entity entity) {
		return entity.level().isClientSide() && entity.getUUID().equals(own) ? ownFiring : entity.getAttachedOrElse(FIRING, 0);
	}

	/** Every tick a player fires some engines, on the server and on their own client (others hear of it from the server). */
	public static void fired(Player player, int engines) {
		if (player instanceof ServerPlayer) {
			THIS_TICK.merge(player.getUUID(), engines, (a, b) -> a | b);
		} else if (player.isLocalPlayer()) {
			ownThisTick |= engines;
		}
	}

	/** What a pack fires with these keys held. */
	static int pack(ThrusterPack.Keys keys, boolean hovers) {
		return (hovers ? HOVER : PACK) | (keys.sprint() && keys.pushing() ? BOOST : 0) | way(keys.forward(), FORWARD, BACK) | way(keys.left(), LEFT, RIGHT) | way(keys.up(), UP, DOWN);
	}

	private static int way(double axis, int plus, int minus) {
		return axis > 0 ? plus : axis < 0 ? minus : 0;
	}

	/** At the end of a server's tick: who has started, stopped or changed over since the last. */
	public static void tick(MinecraftServer server) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			int now = THIS_TICK.getOrDefault(player.getUUID(), 0);

			if (now != firing(player)) {
				player.setAttached(FIRING, now == 0 ? null : now);
			}
		}

		THIS_TICK.clear();
	}

	/** At the end of a client's tick, with its own player (null: none). */
	public static void clientTick(@Nullable Player player) {
		own = player == null ? null : player.getUUID();
		ownFiring = ownThisTick;
		ownThisTick = 0;
	}
}
