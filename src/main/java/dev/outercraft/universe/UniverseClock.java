package dev.outercraft.universe;

import com.mojang.serialization.Codec;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;

/**
 * The universe's own time, which sets where every body is. It runs with the game's tick counter
 * ({@link Level#getGameTime()}, which commands cannot change), plus however far the system has been
 * fast-forwarded, which sleeping through a night does. Saved with the world and sent to clients.
 */
public final class UniverseClock extends SavedData {
	private static final Codec<UniverseClock> CODEC = Codec.LONG.fieldOf("skipped").codec().xmap(UniverseClock::new, clock -> clock.skipped);

	public static final SavedDataType<UniverseClock> TYPE = new SavedDataType<>(OuterCraft.id("universe_clock"), UniverseClock::new, CODEC,
			// Mods have no data-fix type of their own; this one has no fixes for this file's contents.
			DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	/** Ticks the universe is ahead of the game's tick counter, as last loaded (server) or heard (client). */
	private static volatile long current;

	static {
		WorldMemory.ofServer(() -> current = 0);
		WorldMemory.ofClient(() -> current = 0);
	}

	private long skipped;

	private UniverseClock() {
		this(0);
	}

	private UniverseClock(long skipped) {
		this.skipped = skipped;
	}

	/** The universe's time now, in ticks: what orbits are worked out from. */
	public static long time(Level level) {
		return level.getGameTime() + current;
	}

	/** Ticks skipped so far. */
	public static long skipped() {
		return current;
	}

	/** On the client: what the server says. */
	public static void setSkipped(long skipped) {
		current = skipped;
	}

	/** On the server, when it starts: picks up the saved state. */
	public static void load(MinecraftServer server) {
		current = data(server).skipped;
	}

	/** Moves the whole system forward by {@code ticks} and tells every player. */
	public static void skip(MinecraftServer server, long ticks) {
		if (ticks <= 0) {
			return;
		}

		UniverseClock data = data(server);
		data.skipped += ticks;
		data.setDirty();
		current = data.skipped;
		server.getPlayerList().getPlayers().forEach(player ->
				ServerPlayNetworking.send(player, new UniverseClockPayload(current)));
	}

	private static UniverseClock data(MinecraftServer server) {
		return server.overworld().getDataStorage().computeIfAbsent(TYPE);
	}
}
