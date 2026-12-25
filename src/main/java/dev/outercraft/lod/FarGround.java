package dev.outercraft.lod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import org.jspecify.annotations.Nullable;

import com.mojang.serialization.Codec;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.GalaxyWorlds;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * What has changed on the ground of planets and moons, for their far models ({@link BodyLod}), which
 * are otherwise worked out from their descriptions alone and know nothing of what has been built or
 * dug. Kept on the server, which has the chunks, and told to clients (see {@link FarGroundPayload}).
 *
 * <p>Just before the first change near the top of any column of a chunk, what the chunk's columns
 * looked like is kept with it ({@link #BEFORE}: each column's top, its color from above, and its
 * ground). Every few seconds each chunk changed since is measured against that; its changed columns
 * (see {@link FarChanges#changed}) are added up by the far model's tiles, and what is to be shown of
 * them ({@link FarChanges#shown}) is sent to every player in that galaxy. What each chunk adds to its tiles is
 * saved with the world, so a far model shows what was built even where no chunk is loaded.
 *
 * <p>Each galaxy's universe keeps its own ({@link State}, Phase 7f), saved with that level, home's (the overworld's)
 * as it always was.
 */
public final class FarGround {
	/** Changes are measured, and clients told, this often, in ticks. */
	public static final int EVERY = 100;
	/** Only a change this near a column's top, or above it, is one to the ground seen from afar. */
	private static final int NEAR_TOP = 3;
	/** A column's color is looked for this far down through what has none (glass, say). */
	private static final int SEE_THROUGH = 16;
	/** At most this many tiles of a body are sent; more is past a packet's size. */
	private static final int MOST_TILES = 60_000;
	/** The color drawn for a column of water: as the far model draws its seas, so a new lake looks like one. */
	private static final int WATER = BodyLod.SHALLOW_WATER;

	/** What a chunk's columns looked like before anything in them changed: per column, its top and color ({@link FarChanges#column}), then its ground. */
	public static final AttachmentType<int[]> BEFORE = AttachmentRegistry.createPersistent(OuterCraft.id("far_ground_before"),
			Codec.INT_STREAM.xmap(IntStream::toArray, Arrays::stream));

	/** Each galaxy's universe's, by the galaxy's number, as each is first wanted once the server has started. */
	private static final Map<Integer, State> STATES = new HashMap<>();
	/** Whether the server is running a world of OuterCraft's (its states can be wanted). */
	private static boolean running;

	static {
		WorldMemory.ofServer(FarGround::forget);
	}

	/** What one galaxy's universe level keeps. */
	private static final class State {
		final int galaxy;
		final ServerLevel level;
		final Universe universe;
		final Saved saved;
		/** Chunks changed since they were last measured. */
		final Set<Long> dirty = new HashSet<>();
		/** For each body by its {@link BodySpec#number() number}, what has changed in each of its tiles (see {@link FarChanges#shown}). */
		final Map<Integer, Map<Integer, int[]>> tiles = new HashMap<>();
		/** Bodies whose changes clients have not been told of yet. */
		final Set<Integer> tell = new HashSet<>();

		State(int galaxy, ServerLevel level) {
			this.galaxy = galaxy;
			this.level = level;
			universe = UniverseDimension.universe(level);
			saved = level.getDataStorage().computeIfAbsent(Saved.TYPE);
			saved.chunks.forEach((chunk, flat) -> add(this, chunk, flat, 1));
			tell.clear();
		}
	}

	/** A universe level's state, or null for a level that is none (or none is running). */
	private static @Nullable State state(Level level) {
		if (!running || !(level instanceof ServerLevel server) || !UniverseDimension.is(level)) {
			return null;
		}

		int galaxy = Galaxies.number(level);
		State state = STATES.get(galaxy);

		if (state == null || state.level != server) {
			state = new State(galaxy, server);
			STATES.put(galaxy, state);
		}

		return state;
	}

	/** A galaxy's universe level's state, or null if it has none open. */
	private static @Nullable State state(MinecraftServer server, int galaxy) {
		return running ? state(GalaxyWorlds.level(server, galaxy, Galaxies.Part.UNIVERSE)) : null;
	}

	private FarGround() {
	}

	/** Registers what is kept with chunks. */
	public static void init() {
	}

	/**
	 * What is saved with the world: for each changed chunk (by {@link ChunkPos#pack}), what it adds to
	 * its tiles, six numbers a tile: its key ({@link FarChanges#tile(int, int, int)}), how many
	 * columns changed, the sums of their red, green and blue, and of how far their ground moved. The body is the
	 * chunk's: worlds saved before other star systems came (Phase 7b) also kept home's bodies' numbers in the keys'
	 * top bits, which are left alone.
	 */
	private static final class Saved extends SavedData {
		private static final Codec<Saved> CODEC = Codec.unboundedMap(Codec.STRING, Codec.INT_STREAM.xmap(IntStream::toArray, Arrays::stream)).xmap(Saved::new, Saved::saved);

		static final SavedDataType<Saved> TYPE = new SavedDataType<>(OuterCraft.id("far_ground"), Saved::new, CODEC,
				// Mods have no data-fix type of their own; this one has no fixes for this file's contents.
				DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

		private final Map<Long, int[]> chunks = new HashMap<>();

		private Saved() {
		}

		private Saved(Map<String, int[]> saved) {
			saved.forEach((chunk, adds) -> {
				try {
					if (adds.length % 6 == 0) {
						chunks.put(Long.parseLong(chunk), adds);
					}
				} catch (NumberFormatException e) {
					OuterCraft.LOGGER.warn("Far ground: skipping a chunk saved as {}", chunk);
				}
			});
		}

		private Map<String, int[]> saved() {
			Map<String, int[]> out = new HashMap<>();
			chunks.forEach((chunk, adds) -> out.put(Long.toString(chunk), adds));
			return out;
		}
	}

	/**
	 * A block is about to be set: if it is near the top of its column, on a planet's face, the chunk is
	 * measured again soon, and if nothing in it has changed before, what it looks like now is kept
	 * first. Called for every block set, so quick when it is nothing of the kind.
	 */
	public static void changing(Level level, BlockPos pos) {
		if (!running || !(level instanceof ServerLevel server) || level.isOutsideBuildHeight(pos)) {
			return;
		}

		State state = state(level);

		if (state == null) {
			return;
		}

		LevelChunk chunk = level.getChunkAt(pos);

		if (pos.getY() < chunk.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX(), pos.getZ()) - NEAR_TOP) {
			return;
		}

		if (!chunk.hasAttached(BEFORE)) {
			Frame frame = state.universe.frameAt(pos.getX(), pos.getY(), pos.getZ());

			if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
				return;
			}

			chunk.setAttached(BEFORE, columns(server, chunk));
		}

		state.dirty.add(chunk.getPos().pack());
	}

	/** Each column of a chunk as it is: its top and color ({@link FarChanges#column}), then its ground (leaves aside). */
	static int[] columns(ServerLevel level, LevelChunk chunk) {
		int[] columns = new int[512];
		int minX = chunk.getPos().getMinBlockX(), minZ = chunk.getPos().getMinBlockZ();
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();

		for (int dz = 0; dz < 16; dz++) {
			for (int dx = 0; dx < 16; dx++) {
				int x = minX + dx, z = minZ + dz, c = dz * 16 + dx;
				int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z), color = MapColor.NONE.id;

				// Seen from above, through what has no color of its own (glass, say), as the game's maps see.
				for (int y = top; y > top - SEE_THROUGH && color == MapColor.NONE.id && y >= chunk.getMinY(); y--) {
					at.set(x, y, z);
					color = chunk.getBlockState(at).getMapColor(level, at).id;
				}

				columns[c] = FarChanges.column(top, color);
				columns[256 + c] = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
			}
		}

		return columns;
	}

	/** Every so often: measures the chunks changed since, and tells clients what changed. */
	public static void tick(MinecraftServer server) {
		if (server.getTickCount() % EVERY == 0) {
			flush(server);
		}
	}

	/** Measures the chunks changed since they last were, now, in every galaxy, and tells clients what changed. */
	public static void flush(MinecraftServer server) {
		if (!running) {
			return;
		}

		for (State state : List.copyOf(STATES.values())) {
			for (long chunk : state.dirty) {
				LevelChunk loaded = state.level.getChunkSource().getChunkNow(ChunkPos.getX(chunk), ChunkPos.getZ(chunk));

				if (loaded != null) {
					measure(state, loaded);
					RealGround.changed(state.level, loaded);
				}
			}

			state.dirty.clear();

			for (int body : state.tell) {
				FarGroundPayload payload = payload(state, body);

				for (ServerPlayer player : server.getPlayerList().getPlayers()) {
					// A galaxy's tiles, to those in it (Phase 7f).
					if (Galaxies.number(player.level()) == state.galaxy) {
						ServerPlayNetworking.send(player, payload);
					}
				}
			}

			state.tell.clear();
		}
	}

	/** A chunk is leaving memory: if it has changed since it was last measured, it is measured now. */
	public static void unloaded(ServerLevel level, LevelChunk chunk) {
		State state = running && UniverseDimension.is(level) ? STATES.get(Galaxies.number(level)) : null;

		if (state != null && state.level == level && state.dirty.remove(chunk.getPos().pack())) {
			measure(state, chunk);
			RealGround.changed(level, chunk);
		}
	}

	/** Measures a chunk against what it looked like before anything changed, and puts what it adds to its tiles in place of what it added before. */
	private static void measure(State state, LevelChunk chunk) {
		int[] before = chunk.getAttached(BEFORE);

		if (before == null || before.length != 512) {
			return;
		}

		int[] now = columns(state.level, chunk);
		Universe universe = state.universe;
		Map<Integer, int[]> adds = new HashMap<>();
		int minX = chunk.getPos().getMinBlockX(), minZ = chunk.getPos().getMinBlockZ();

		for (int c = 0; c < 256; c++) {
			if (!FarChanges.changed(before[c], before[256 + c], now[c], now[256 + c])) {
				continue;
			}

			int x = minX + (c & 15), z = minZ + (c >> 4);
			Frame frame = universe.groundFrameAt(x, z);

			if (frame == null || !frame.isFace() || !frame.body().hasSurface()) {
				continue;
			}

			BodySpec body = frame.body();
			int r = body.halfWidth(), tile = BodyLod.tileSize(r, BodyLod.DETAILED);
			double lx = x - frame.transform().originX() + 0.5, lz = z - frame.transform().originZ() + 0.5;

			// Columns past the face's edges are the neighbors' ground, which their own faces' maps keep.
			if (Math.abs(lx) >= r || Math.abs(lz) >= r) {
				continue;
			}

			int key = FarChanges.tile(frame.face().ordinal(), (int) ((lx + r) / tile), (int) ((lz + r) / tile));
			int color = colorOf(FarChanges.colorId(now[c]));
			int[] add = adds.computeIfAbsent(key, k -> new int[5]);
			add[0]++;
			add[1] += color >> 16 & 0xFF;
			add[2] += color >> 8 & 0xFF;
			add[3] += color & 0xFF;
			add[4] += now[256 + c] - before[256 + c];
		}

		int[] flat = new int[adds.size() * 6];
		int k = 0;

		for (Map.Entry<Integer, int[]> entry : adds.entrySet()) {
			flat[k++] = entry.getKey();
			System.arraycopy(entry.getValue(), 0, flat, k, 5);
			k += 5;
		}

		long pos = chunk.getPos().pack();
		int[] old = flat.length == 0 ? state.saved.chunks.remove(pos) : state.saved.chunks.put(pos, flat);

		if (old == null && flat.length == 0) {
			return;
		}

		add(state, pos, old, -1);
		add(state, pos, flat, 1);
		state.saved.setDirty();
	}

	/**
	 * Adds (or with {@code sign} -1, takes away) what a chunk adds to its tiles, noting the bodies whose clients are to
	 * be told. The body is the one whose face the chunk is in.
	 */
	private static void add(State state, long chunk, int @Nullable [] flat, int sign) {
		if (flat == null) {
			return;
		}

		int body = state.universe.geometry().bodyIndexAt(ChunkPos.getX(chunk) * 16 + 8, ChunkPos.getZ(chunk) * 16 + 8);

		if (body < 0) {
			return;
		}

		for (int k = 0; k + 5 < flat.length; k += 6) {
			Map<Integer, int[]> tiles = state.tiles.computeIfAbsent(body, b -> new HashMap<>());
			int[] sum = tiles.computeIfAbsent(FarChanges.tileOf(flat[k]), t -> new int[5]);

			for (int n = 0; n < 5; n++) {
				sum[n] += sign * flat[k + 1 + n];
			}

			if (sum[0] <= 0) {
				tiles.remove(FarChanges.tileOf(flat[k]));
			}

			state.tell.add(body);
		}
	}

	/** The color of a column's top seen from above, from its color's id; water as the far model draws seas. */
	private static int colorOf(int id) {
		return id == MapColor.WATER.id ? WATER : MapColor.byId(id).col;
	}

	/** What is to be shown of a body of home's galaxy's changes (see {@link FarChanges#shown}). */
	public static FarGroundPayload payload(int body) {
		State state = STATES.get(0);
		return state == null ? new FarGroundPayload(body, new int[0]) : payload(state, body);
	}

	/** What is to be shown of a body of a galaxy's changes (see {@link FarChanges#shown}). */
	public static FarGroundPayload payload(MinecraftServer server, int galaxy, int body) {
		State state = state(server, galaxy);
		return state == null ? new FarGroundPayload(body, new int[0]) : payload(state, body);
	}

	private static FarGroundPayload payload(State state, int body) {
		Map<Integer, int[]> tiles = state.tiles.getOrDefault(body, Map.of());
		BodySpec spec = state.universe.bodyOfNumber(body);
		int[] shown = spec == null ? new int[0] : FarChanges.shown(spec.halfWidth(), tiles);

		if (shown.length > 3 * MOST_TILES) {
			OuterCraft.LOGGER.warn("Far ground: {} tiles of body {} changed; telling clients of the first {}", shown.length / 3, body, MOST_TILES);
			shown = Arrays.copyOf(shown, 3 * MOST_TILES);
		}

		return new FarGroundPayload(body, shown);
	}

	/** For a player arriving in a galaxy (or joining in it): what is shown of every one of its bodies' changes. */
	public static List<FarGroundPayload> everything(ServerPlayer player) {
		List<FarGroundPayload> all = new ArrayList<>();
		State state = state(player.level().getServer(), Galaxies.number(player.level()));

		if (state == null) {
			return all;
		}

		for (int body : state.tiles.keySet()) {
			FarGroundPayload payload = payload(state, body);

			if (payload.changes().length > 0) {
				all.add(payload);
			}
		}

		return all;
	}

	/** When the server starts: what changed, as saved with the world, in every galaxy's universe open (others' as they open). */
	public static void load(MinecraftServer server) {
		forget();
		running = UniverseDimension.is(server.overworld());

		for (ServerLevel level : server.getAllLevels()) {
			state(level);
		}
	}

	private static void forget() {
		STATES.clear();
		running = false;
	}

	/** For tests: what has changed in a body of home's galaxy's tiles, as kept on the server. */
	public static Map<Integer, int[]> tilesOf(int body) {
		State state = STATES.get(0);
		return state == null ? Map.of() : Map.copyOf(state.tiles.getOrDefault(body, Map.of()));
	}

	/** For tests: what has changed in a body of a galaxy's tiles, as kept on the server. */
	public static Map<Integer, int[]> tilesOf(MinecraftServer server, int galaxy, int body) {
		State state = state(server, galaxy);
		return state == null ? Map.of() : Map.copyOf(state.tiles.getOrDefault(body, Map.of()));
	}
}
