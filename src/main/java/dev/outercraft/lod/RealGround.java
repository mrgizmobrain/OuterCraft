package dev.outercraft.lod;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;

import dev.outercraft.OuterCraft;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * What the chunks of planets' faces really look like from afar, trees, structures and builds and all:
 * a summary of every chunk the server has made, kept on disk, and sent to players for the chunks round
 * them along their face, where clients draw it in place of the far ground worked out from the seed
 * (see {@code GroundRings}). Chunks round players that have never been made are made in the background,
 * a few at a time while the server has time to spare, as Distant Horizons' distant generation does.
 *
 * <p>A summary has, for each column ({@code x + 16 * z} in the chunk), {@link #PER_COLUMN} numbers: the
 * top of its ground (anything solid, or water, below any leaves) and the block there, the bottom and
 * top of any leaves over it and their block, and under water (or lava) the top of the floor and its
 * block (0 if none was found: near an edge, the cells under a deep sea can be the neighboring face's),
 * and the biome at its top (as {@link dev.outercraft.worldgen.PlanetBiome#ordinal} + 1; 0 for none of
 * planets; in its low 16 bits, see {@link #biomeOf}; and above those, the biome as the game has it, {@link #realBiomeOf}),
 * which tints grass, leaves and water, and the brightest
 * light anything on its ground gives off (a torch, a lantern, lava; {@link #glowOf}), so lights show from afar
 * at night; and the log of a tree's trunk standing in the column under its crown (0 if none). A tree's logs
 * under or among its leaves are not the ground (taken for it, a far tree stood as a pillar from the ground to
 * its top), and its crown ends where two blocks of air come under its leaves (a bush under a tree is not part of
 * it; taken for it, the crown hung to the ground). Heights are above the face's nominal surface, as
 * {@link PlanetTerrain#groundOffset} gives them, and blocks are by {@link Block#getId} (0: none).
 *
 * <p>Each galaxy's universe keeps its own ({@link Store}, Phase 7f): home's in the world's folder's
 * {@code outercraft_far_ground}, as it always was, galaxy n's in {@code outercraft_far_ground_galaxy_n} beside it.
 *
 * <p>Server thread only.
 */
public final class RealGround {
	public static final int PER_COLUMN = 9;
	public static final int SIZE = 256 * PER_COLUMN;

	/** How many chunks round a player, along their face, are sent, and made where never made. */
	public static final int REACH = 32;

	/** Summaries are sent, and what to make chosen, this often (ticks). */
	private static final int EVERY = 10;
	/** At most this many summaries go to a player each time; and so many to a packet. */
	private static final int SENDS = 64, PER_PACKET = 16;
	/**
	 * At most this many chunks are being made for the far ground at once, and only while the server's ticks take less
	 * than this; one not made within {@link #MAKING_TICKS} is given up on (tried again later).
	 */
	private static final int MAKING = 2, MAKING_TICKS = 600;
	private static final long SPARE_NANOS = 25_000_000L;
	/** None are made for this long (ticks) after a player has jumped somewhere (teleported, or gone fast), while the chunks round them load; nor while the server has this many tasks waiting. */
	private static final int QUIET = 200, BUSY = 16;
	/** How far down from a column's highest block it is looked through for its ground. */
	private static final int SCAN = 128;
	/** Chunks a side in each file. */
	private static final int REGION = 32;
	/** Summaries are written out this often (ticks), and when the server stops. */
	private static final int SAVE_EVERY = 1200;

	/** What one galaxy's universe level keeps. */
	private static final class Store {
		final ServerLevel level;
		final Path folder;
		final Map<Long, int[]> summaries = new HashMap<>();
		/** How many times each chunk has been summed up since the server started: a player is sent a chunk again when it has been since. */
		final Map<Long, Integer> versions = new HashMap<>();
		final Set<Long> regionsRead = new HashSet<>();
		final Set<Long> regionsChanged = new HashSet<>();
		final Map<UUID, Map<Long, Integer>> sent = new HashMap<>();
		/** Chunks being made for the far ground (with the server tick each was asked for), and those to make next, nearest a player first. */
		final Map<Long, Integer> makingNow = new HashMap<>();
		final List<Long> toMake = new ArrayList<>();
		/** Where each player's chunk was when last looked at, and until when (server ticks) no chunks are made. */
		final Map<UUID, Long> where = new HashMap<>();
		int quietUntil;

		Store(ServerLevel level, Path folder) {
			this.level = level;
			this.folder = folder;
		}
	}

	/** Each galaxy's universe's, by the galaxy's number, as each is first wanted once the server has started. */
	private static final Map<Integer, Store> STORES = new HashMap<>();
	/** The world's folder, while the server runs a world of OuterCraft's. */
	private static @Nullable Path root;

	/** A column's biome from its summary's last number (as {@link dev.outercraft.worldgen.PlanetBiome#ordinal} + 1; 0 for none). */
	public static int biomeOf(int value) {
		return value & 0xFFFF;
	}

	/** How many biomes a summary can tell apart by their own registry numbers (see {@link #realBiomeOf}). */
	private static final int REAL_BIOMES = 1 << 12;

	/**
	 * A column's biome as the game has it (Terralith's, Biomes O' Plenty's, or vanilla's own), from its summary's
	 * last number: its number in the biome registry (which the server sends the client in the same order) + 1;
	 * 0 for none known (summaries from before 2026-12-08, or past {@link #REAL_BIOMES}).
	 */
	public static int realBiomeOf(int value) {
		return value >>> 20;
	}

	/** The brightest light given off on a column's ground, 0 to 15, from its summary's last number (0 in summaries from before 2026-12-07). */
	public static int glowOf(int value) {
		return (value >>> 16) & 15;
	}

	/** For tests: how many chunks have been summed up, and asked to be made, since the server started. */
	public static int summed, made;

	private RealGround() {
	}

	public static void load(MinecraftServer server) {
		forget();

		if (UniverseDimension.is(server.overworld())) {
			root = server.getWorldPath(LevelResource.ROOT);

			for (ServerLevel level : server.getAllLevels()) {
				store(level);
			}
		}
	}

	public static void forget() {
		STORES.clear();
		root = null;
		summed = made = 0;
	}

	/** A universe level's store, or null for a level that is none (or none is running). */
	private static @Nullable Store store(Level level) {
		if (root == null || !(level instanceof ServerLevel server) || !UniverseDimension.is(level)) {
			return null;
		}

		int galaxy = Galaxies.number(level);
		Store store = STORES.get(galaxy);

		if (store == null || store.level != server) {
			if (store != null) {
				save(store);
			}

			store = new Store(server, root.resolve(galaxy == 0 ? "outercraft_far_ground" : "outercraft_far_ground_galaxy_" + galaxy));
			STORES.put(galaxy, store);
		}

		return store;
	}

	/** A player has left: what they were sent is forgotten. */
	public static void left(ServerPlayer player) {
		for (Store store : STORES.values()) {
			store.sent.remove(player.getUUID());
			store.where.remove(player.getUUID());
		}
	}

	/** A chunk has been loaded: summed up if new, or if it never was. */
	public static void loaded(ServerLevel level, LevelChunk chunk, boolean generated) {
		Store store = store(level);

		if (store != null && (generated || summary(store, chunk.getPos().pack()) == null)) {
			sumUp(store, chunk);
		}

		if (store != null) {
			store.makingNow.remove(chunk.getPos().pack());
		}
	}

	/** A chunk is leaving memory, or what is on top of it has changed: summed up again. */
	public static void changed(ServerLevel level, LevelChunk chunk) {
		Store store = store(level);

		if (store != null) {
			sumUp(store, chunk);
		}
	}

	/** A chunk of home's galaxy's summary, read from disk if need be; null if it has none. */
	public static int @Nullable [] summary(long chunk) {
		Store store = STORES.get(0);
		return store == null ? null : summary(store, chunk);
	}

	/** A chunk of a universe level's summary, read from disk if need be; null if it has none. */
	public static int @Nullable [] summary(ServerLevel level, long chunk) {
		Store store = store(level);
		return store == null ? null : summary(store, chunk);
	}

	private static int @Nullable [] summary(Store store, long chunk) {
		long region = region(chunk);

		if (store.regionsRead.add(region)) {
			read(store, region);
		}

		return store.summaries.get(chunk);
	}

	private static long region(long chunk) {
		return ChunkPos.pack(Math.floorDiv(ChunkPos.getX(chunk), REGION), Math.floorDiv(ChunkPos.getZ(chunk), REGION));
	}

	private static void sumUp(Store store, LevelChunk chunk) {
		ChunkPos pos = chunk.getPos();
		Frame frame = UniverseDimension.universe(store.level).groundFrameAt(pos.getMinBlockX() + 8, pos.getMinBlockZ() + 8);

		if (frame == null || !frame.isFace()) {
			return;
		}

		int[] summary = sumUp(chunk, frame.transform().originY() + frame.body().halfWidth());
		long key = pos.pack();
		summed++;

		// Unchanged (a chunk let go of as it was, or changed out of sight below its top): not sent again.
		if (Arrays.equals(summary(store, key), summary)) {
			return;
		}

		store.summaries.put(key, summary);
		store.versions.merge(key, 1, Integer::sum);
		store.regionsChanged.add(region(key));
	}

	/**
	 * Sums up a chunk.
	 *
	 * @param surface the world height of the face's nominal surface
	 */
	static int[] sumUp(LevelChunk chunk, int surface) {
		int[] summary = new int[SIZE];
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();

		for (int z = 0; z < 16; z++) {
			for (int x = 0; x < 16; x++) {
				int at = (x + 16 * z) * PER_COLUMN;
				int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
				int crownTop = Integer.MIN_VALUE, crownBottom = 0, glow = 0, gap = 0;
				BlockState leaves = null, log = null;
				// Under a crown's leaves: still in it, or below it (the crown has ended).
				boolean crownEnded = false;

				for (int y = top; y >= Math.max(top - SCAN, chunk.getMinY()); y--) {
					BlockState state = chunk.getBlockState(pos.set(x0 + x, y, z0 + z));

					if (state.isAir()) {
						if (leaves != null && ++gap >= 2) {
							crownEnded = true;
						}

						continue;
					}

					glow = Math.max(glow, state.getLightEmission());

					if (state.is(BlockTags.LEAVES)) {
						if (leaves == null) {
							leaves = state;
							crownTop = y + 1;
						}

						if (!crownEnded) {
							crownBottom = y;
							gap = 0;
						}

						continue;
					}

					// A tree's trunk (and the logs among its leaves) under its crown.
					if (leaves != null && state.is(BlockTags.LOGS)) {
						continue;
					}

					// Snow lying on a tree's crown is not the ground under it (taken for it, a snowy tree stood as a white pillar).
					if (state.is(Blocks.SNOW)) {
						boolean onLeaves = chunk.getBlockState(pos.set(x0 + x, y - 1, z0 + z)).is(BlockTags.LEAVES);
						pos.set(x0 + x, y, z0 + z);

						if (onLeaves) {
							continue;
						}
					}

					// Plants, torches and the like are not the ground.
					if (state.getFluidState().isEmpty() && state.getCollisionShape(chunk, pos).isEmpty() && !state.is(Blocks.SNOW)) {
						continue;
					}

					summary[at] = y + 1 - surface;
					summary[at + 1] = Block.getId(state);
					// A trunk stands on the ground (a branch higher up is no trunk).
					BlockState onIt = chunk.getBlockState(pos.set(x0 + x, y + 1, z0 + z));

					if (leaves != null && onIt.is(BlockTags.LOGS)) {
						log = onIt;
					}
					Holder<Biome> real = chunk.getNoiseBiome(QuartPos.fromBlock(x0 + x),
							QuartPos.fromBlock(y), QuartPos.fromBlock(z0 + z));
					PlanetBiome biome = real.unwrapKey().map(key -> PlanetBiome.byKey(key.identifier().toString())).orElse(null);
					int realId = chunk.getLevel().registryAccess().lookupOrThrow(Registries.BIOME).getId(real.value());
					summary[at + 7] = (biome == null ? 0 : biome.ordinal() + 1) | (realId >= 0 && realId < REAL_BIOMES - 1 ? realId + 1 : 0) << 20;

					// Under water, its floor.
					if (state.getBlock() instanceof LiquidBlock) {
						for (int below = y - 1; below >= Math.max(y - SCAN, chunk.getMinY()); below--) {
							BlockState under = chunk.getBlockState(pos.set(x0 + x, below, z0 + z));

							if (under.isAir()) {
								break;
							}

							if (under.getFluidState().isEmpty() || !under.getCollisionShape(chunk, pos).isEmpty()) {
								summary[at + 5] = below + 1 - surface;
								summary[at + 6] = Block.getId(under);
								break;
							}
						}
					}

					break;
				}

				summary[at + 7] |= Math.min(glow, 15) << 16;

				if (leaves != null) {
					summary[at + 2] = crownBottom - surface;
					summary[at + 3] = crownTop - surface;
					summary[at + 4] = Block.getId(leaves);
					summary[at + 8] = log == null ? 0 : Block.getId(log);
				}
			}
		}

		return summary;
	}

	/** Every tick: sends what players are near, makes chunks never made, and every so often writes summaries out; in every galaxy. */
	public static void tick(MinecraftServer server) {
		if (root == null) {
			return;
		}

		for (Store store : List.copyOf(STORES.values())) {
			tick(server, store);
		}

		if (server.getTickCount() % SAVE_EVERY == 0) {
			save();
		}
	}

	private static void tick(MinecraftServer server, Store store) {
		ServerLevel level = store.level;

		if (server.getTickCount() % EVERY == 0) {
			store.toMake.clear();

			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				if (player.level() == level) {
					long now = player.chunkPosition().pack();
					Long before = store.where.put(player.getUUID(), now);

					if (before == null || Math.max(Math.abs(ChunkPos.getX(before) - ChunkPos.getX(now)), Math.abs(ChunkPos.getZ(before) - ChunkPos.getZ(now))) > 2) {
						store.quietUntil = server.getTickCount() + QUIET;
					}

					send(store, player);
				}
			}
		}

		store.makingNow.values().removeIf(asked -> server.getTickCount() - asked > MAKING_TICKS);

		while (store.makingNow.size() < MAKING && !store.toMake.isEmpty() && server.getTickCount() >= store.quietUntil && server.getAverageTickTimeNanos() < SPARE_NANOS
				&& level.getChunkSource().getPendingTasksCount() < BUSY) {
			long chunk = store.toMake.removeFirst();

			// A ticket of its own, so the chunk is made in the background: asking for it (getChunkFuture) on the server's
			// thread waits there until it is made, holding up the tick by as long (up to 80 ms each, measured 2026-12-19).
			// Once loaded, it is summed up (loaded) and let go of.
			if (store.makingNow.putIfAbsent(chunk, server.getTickCount()) == null) {
				made++;
				level.getChunkSource().addTicketWithRadius(OuterCraft.FAR_GROUND_TICKET, new ChunkPos(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)), 0);
			}
		}
	}

	/**
	 * Sends a player the summaries round them they have not had (nearest first), and notes the chunks
	 * there never made: along their own face, and over its edges along the neighboring faces, the
	 * player's place folded over the edge onto each.
	 */
	private static void send(Store store, ServerPlayer player) {
		Universe universe = UniverseDimension.universe(store.level);
		Frame frame = universe.frameAt(player.getX(), player.getY(), player.getZ());

		if (frame == null || !frame.isFace()) {
			return;
		}

		BodySpec body = frame.body();
		int r = body.halfWidth(), reach = r + PlanetTerrain.of(body).maxRise() + 16;
		Map<Long, Integer> sent = store.sent.computeIfAbsent(player.getUUID(), id -> new HashMap<>());
		List<Long> chunks = new ArrayList<>();
		List<int[]> summaries = new ArrayList<>();
		gather(store, frame.transform(), player.chunkPosition().x(), player.chunkPosition().z(), REACH, reach, sent, chunks, summaries);
		Vector3d inBody = frame.transform().plotToBody(new Vector3d(player.getX(), player.getY(), player.getZ()), new Vector3d());

		for (CubeFace face : CubeFace.ALL) {
			if (face == frame.face()) {
				continue;
			}

			Vector3d local = face.bodyToLocal().apply(inBody, new Vector3d());
			// How far the player is from the edge this face shares with theirs (as far below its plane as that).
			double away = r - local.y;
			int rings = REACH - (int) Math.ceil(away / 16);

			if (away < 0 || rings <= 0) {
				continue;
			}

			// The player's place folded over the edge: as far past the edge on this face's map as they are short of it on theirs.
			double x = Math.abs(local.x) >= Math.abs(local.z) ? Math.signum(local.x) * (r + away) : local.x;
			double z = Math.abs(local.z) > Math.abs(local.x) ? Math.signum(local.z) * (r + away) : local.z;
			FaceTransform map = body.faceTransform(face);
			gather(store, map, (int) Math.floor((map.originX() + x) / 16), (int) Math.floor((map.originZ() + z) / 16), rings, reach, sent, chunks, summaries);
		}

		for (int from = 0; from < chunks.size(); from += PER_PACKET) {
			int to = Math.min(chunks.size(), from + PER_PACKET);
			long[] keys = chunks.subList(from, to).stream().mapToLong(Long::longValue).toArray();
			ServerPlayNetworking.send(player, new RealGroundPayload(keys, summaries.subList(from, to).toArray(int[][]::new)));
		}
	}

	/**
	 * Adds the summaries of a face's chunks in rings round one, nearest first, that a player has not had
	 * (up to {@link #SENDS} in all), and notes those never made.
	 *
	 * @param reach how far from the face's middle its map's chunks are
	 */
	private static void gather(Store store, FaceTransform face, int centerX, int centerZ, int rings, int reach, Map<Long, Integer> sent, List<Long> chunks,
			List<int[]> summaries) {
		for (int ring = 0; ring <= rings && chunks.size() < SENDS; ring++) {
			for (int dx = -ring; dx <= ring; dx++) {
				for (int dz = -ring; dz <= ring; dz++) {
					if (Math.max(Math.abs(dx), Math.abs(dz)) != ring || chunks.size() >= SENDS) {
						continue;
					}

					int cx = centerX + dx, cz = centerZ + dz;

					// Only the face's own map.
					if (Math.abs(cx * 16 + 8 - face.originX()) > reach || Math.abs(cz * 16 + 8 - face.originZ()) > reach) {
						continue;
					}

					long key = ChunkPos.pack(cx, cz);
					int[] summary = summary(store, key);

					if (summary == null) {
						if (!store.makingNow.containsKey(key) && !store.toMake.contains(key) && store.toMake.size() < 4 * MAKING) {
							store.toMake.add(key);
						}

						continue;
					}

					int version = store.versions.getOrDefault(key, 0);
					Integer had = sent.get(key);

					if (had == null || had != version) {
						sent.put(key, version);
						chunks.add(key);
						summaries.add(summary);
					}
				}
			}
		}
	}

	/**
	 * Writes out the summaries changed since they last were, in every galaxy: what to write is taken on the server's
	 * thread, and written on a thread of its own (the performance pass, round 2, 2026-12-19: written there, each region
	 * file gzipped an int at a time after a search of every summary for the region's, it held up a tick by up to a
	 * second, once a minute while exploring).
	 */
	public static void save() {
		for (Store store : STORES.values()) {
			save(store);
		}
	}

	/** Waits for what is being written out (as the server stops, before the next world may read it). */
	public static void finishSaving() {
		writing.join();
	}

	/** The thread the summaries are written on, in turn, and the last writing given it. */
	private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "OuterCraft far ground saving");
		thread.setDaemon(true);
		return thread;
	});
	private static CompletableFuture<Void> writing = CompletableFuture.completedFuture(null);

	private static void save(Store store) {
		if (store.regionsChanged.isEmpty()) {
			return;
		}

		// Each changed region's chunks, in one look over them all, with their summaries as they are now (a changed
		// summary is a new array, never changed in place, so these stay as they are while written).
		Map<Long, List<Map.Entry<Long, int[]>>> byRegion = new HashMap<>();

		for (long region : store.regionsChanged) {
			byRegion.put(region, new ArrayList<>());
		}

		for (Map.Entry<Long, int[]> entry : store.summaries.entrySet()) {
			List<Map.Entry<Long, int[]>> chunks = byRegion.get(region(entry.getKey()));

			if (chunks != null) {
				chunks.add(Map.entry(entry.getKey(), entry.getValue()));
			}
		}

		store.regionsChanged.clear();
		Path folder = store.folder;
		writing = writing.thenRunAsync(() -> byRegion.forEach((region, chunks) -> write(folder, region, chunks)), WRITER);
	}

	private static void write(Path folder, long region, List<Map.Entry<Long, int[]>> chunks) {
		int rx = ChunkPos.getX(region), rz = ChunkPos.getZ(region);

		try {
			Files.createDirectories(folder);
			Path file = file(folder, region), temporary = folder.resolve(rx + "." + rz + ".tmp");

			try (OutputStream out = Files.newOutputStream(temporary);
					DataOutputStream data = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(out), 1 << 16))) {
				data.writeInt(SIZE);
				data.writeInt(chunks.size());

				for (Map.Entry<Long, int[]> chunk : chunks) {
					data.writeLong(chunk.getKey());

					for (int value : chunk.getValue()) {
						data.writeInt(value);
					}
				}
			}

			Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException | RuntimeException e) {
			OuterCraft.LOGGER.warn("Could not save the far ground's summaries of region {}, {} in {}", rx, rz, folder, e);
		}
	}

	private static Path file(Path folder, long region) {
		return folder.resolve(ChunkPos.getX(region) + "." + ChunkPos.getZ(region) + ".bin");
	}

	private static void read(Store store, long region) {
		Path file = file(store.folder, region);

		if (!Files.exists(file)) {
			return;
		}

		try (InputStream in = Files.newInputStream(file); DataInputStream data = new DataInputStream(new BufferedInputStream(new GZIPInputStream(in), 1 << 16))) {
			if (data.readInt() != SIZE) {
				return;
			}

			int count = data.readInt();

			for (int k = 0; k < count; k++) {
				long chunk = data.readLong();
				int[] summary = new int[SIZE];

				for (int v = 0; v < SIZE; v++) {
					summary[v] = data.readInt();
				}

				store.summaries.putIfAbsent(chunk, summary);
			}
		} catch (IOException e) {
			OuterCraft.LOGGER.warn("Could not read the far ground's summaries from {}", file, e);
		}
	}
}
