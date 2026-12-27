package dev.outercraft;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;

/**
 * What is remembered of the world being played, all forgotten from here as it closes: the next one opened would otherwise begin with
 * it, or its memory be held until the game is quit. A class that keeps something of a world, or of a player in it, in a static
 * field says so where the field is:
 *
 * <pre>{@code private static final Map<UUID, Double> OWED = WorldMemory.ofPlayers(new HashMap<>());}</pre>
 *
 * It says it when it is first used, so a class that never was has nothing to forget. {@code WorldMemoryTest} looks through the
 * sources for fields that nobody forgets.
 */
public final class WorldMemory {
	/** What to do when a server has stopped, when a client has left its world, and for either of the two (see {@link #ofWorld}). */
	private static final List<Runnable> SERVER = new CopyOnWriteArrayList<>(), CLIENT = new CopyOnWriteArrayList<>(), WORLD = new CopyOnWriteArrayList<>();
	/** What to do with each player who leaves a server. */
	private static final List<Consumer<UUID>> PLAYERS = new CopyOnWriteArrayList<>();

	private WorldMemory() {
	}

	/** What a server keeps: forgotten once it has stopped (its chunks unloaded and its players gone by then). */
	public static void ofServer(Runnable forget) {
		SERVER.add(forget);
	}

	public static <K, V> Map<K, V> ofServer(Map<K, V> kept) {
		SERVER.add(kept::clear);
		return kept;
	}

	public static <T> List<T> ofServer(List<T> kept) {
		SERVER.add(kept::clear);
		return kept;
	}

	/** What a server keeps of each player: forgotten as they leave. (Those in a world as it closes need not be seen to leave it: see the others.) */
	public static void ofPlayers(Consumer<UUID> forget) {
		PLAYERS.add(forget);
	}

	/** What a server keeps by player: a player's forgotten as they leave, everyone's once it has stopped. */
	public static <V> Map<UUID, V> ofPlayers(Map<UUID, V> kept) {
		PLAYERS.add(kept::remove);
		return ofServer(kept);
	}

	public static Set<UUID> ofPlayers(Set<UUID> kept) {
		PLAYERS.add(kept::remove);
		SERVER.add(kept::clear);
		return kept;
	}

	/** What a client keeps of the world it is in: forgotten as it leaves it. (In single player its server is still closing then.) */
	public static void ofClient(Runnable forget) {
		CLIENT.add(forget);
	}

	public static <K, V> Map<K, V> ofClient(Map<K, V> kept) {
		CLIENT.add(kept::clear);
		return kept;
	}

	public static <T> Set<T> ofClient(Set<T> kept) {
		CLIENT.add(kept::clear);
		return kept;
	}

	public static <T> List<T> ofClient(List<T> kept) {
		CLIENT.add(kept::clear);
		return kept;
	}

	/**
	 * What server and client both go by, in single player the very same: forgotten once a world's server has stopped, or as a client
	 * leaves another's. So is what is worked out from a world's seed (its galaxy, its planets' ground), which would come out the
	 * same again, but takes up memory.
	 */
	public static void ofWorld(Runnable forget) {
		WORLD.add(forget);
	}

	public static <K, V> Map<K, V> ofWorld(Map<K, V> kept) {
		WORLD.add(kept::clear);
		return kept;
	}

	/** Has servers forget as they stop and as players leave. (A client does it itself: see {@code OuterCraftClient}.) */
	static void init() {
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> serverStopped());
		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> playerLeft(handler.player.getUUID()));
	}

	public static void serverStopped() {
		SERVER.forEach(WorldMemory::forget);
		WORLD.forEach(WorldMemory::forget);
	}

	public static void playerLeft(UUID player) {
		PLAYERS.forEach(kept -> forget(() -> kept.accept(player)));
	}

	/** A client has left its world. {@code served}: a world is served from this game (the one it left, or one opened since), which goes on needing what is its own. */
	public static void clientLeft(boolean served) {
		CLIENT.forEach(WorldMemory::forget);

		if (!served) {
			WORLD.forEach(WorldMemory::forget);
		}
	}

	/** One failing keeps none of the others from it. */
	private static void forget(Runnable forget) {
		try {
			forget.run();
		} catch (RuntimeException e) {
			OuterCraft.LOGGER.error("Something of the world just left could not be forgotten", e);
		}
	}
}
