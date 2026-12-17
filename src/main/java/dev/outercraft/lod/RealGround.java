package dev.outercraft.lod;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;

import dev.outercraft.OuterCraft;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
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
	/** At most this many chunks are being made for the far ground at once, and only while the server's ticks take less than this. */
	private static final int MAKING = 2;
	private static final long SPARE_NANOS = 25_000_000L;
	/** None are made for this long (ticks) after a player has jumped somewhere (teleported, or gone fast), while the chunks round them load; nor while the server has this many tasks waiting. */
	private static final int QUIET = 200, BUSY = 16;
	/** How far down from a column's highest block it is looked through for its ground. */
	private static final int SCAN = 128;
	/** Chunks a side in each file. */
	private static final int REGION = 32;
	/** Summaries are written out this often (ticks), and when the server stops. */
	private static final int SAVE_EVERY = 1200;

	private static final Map<Long, int[]> SUMMARIES = new HashMap<>();
	/** How many times each chunk has been summed up since the server started: a player is sent a chunk again when it has been since. */
	private static final Map<Long, Integer> VERSIONS = new HashMap<>();
	private static final Set<Long> REGIONS_READ = new HashSet<>();
	private static final Set<Long> REGIONS_CHANGED = new HashSet<>();
	private static final Map<UUID, Map<Long, Integer>> SENT = new HashMap<>();
	/** Chunks being made for the far ground, and those to make next, nearest a player first. */
	private static final Set<Long> MAKING_NOW = new HashSet<>();
	private static final List<Long> TO_MAKE = new ArrayList<>();
	/** Where each player's chunk was when last looked at, and until when (server ticks) no chunks are made. */
	private static final Map<UUID, Long> WHERE = new HashMap<>();
	private static int quietUntil;
	private static @Nullable Path folder;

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
			folder = server.getWorldPath(LevelResource.ROOT).resolve("outercraft_far_ground");
		}
	}

	public static void forget() {
		SUMMARIES.clear();
		VERSIONS.clear();
		REGIONS_READ.clear();
		REGIONS_CHANGED.clear();
		SENT.clear();
		WHERE.clear();
		quietUntil = 0;
		MAKING_NOW.clear();
		TO_MAKE.clear();
		folder = null;
		summed = made = 0;
	}

	/** A player has left: what they were sent is forgotten. */
	public static void left(ServerPlayer player) {
		SENT.remove(player.getUUID());
		WHERE.remove(player.getUUID());
	}

	/** A chunk has been loaded: summed up if new, or if it never was. */
	public static void loaded(ServerLevel level, LevelChunk chunk, boolean generated) {
		if (folder != null && UniverseDimension.isHome(level) && (generated || summary(chunk.getPos().pack()) == null)) {
			sumUp(level, chunk);
		}
	}

	/** A chunk is leaving memory, or what is on top of it has changed: summed up again. */
	public static void changed(ServerLevel level, LevelChunk chunk) {
		if (folder != null && UniverseDimension.isHome(level)) {
			sumUp(level, chunk);
		}
	}

	/** A chunk's summary, read from disk if need be; null if it has none. */
	public static int @Nullable [] summary(long chunk) {
		long region = region(chunk);

		if (REGIONS_READ.add(region)) {
			read(region);
		}

		return SUMMARIES.get(chunk);
	}

	private static long region(long chunk) {
		return ChunkPos.pack(Math.floorDiv(ChunkPos.getX(chunk), REGION), Math.floorDiv(ChunkPos.getZ(chunk), REGION));
	}

	private static void sumUp(ServerLevel level, LevelChunk chunk) {
		ChunkPos pos = chunk.getPos();
		Frame frame = UniverseDimension.universe(level).groundFrameAt(pos.getMinBlockX() + 8, pos.getMinBlockZ() + 8);

		if (frame == null || !frame.isFace()) {
			return;
		}

		int[] summary = sumUp(chunk, frame.transform().originY() + frame.body().halfWidth());
		long key = pos.pack();
		summary(key);
		SUMMARIES.put(key, summary);
		VERSIONS.merge(key, 1, Integer::sum);
		REGIONS_CHANGED.add(region(key));
		summed++;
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
					net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> real = chunk.getNoiseBiome(net.minecraft.core.QuartPos.fromBlock(x0 + x),
							net.minecraft.core.QuartPos.fromBlock(y), net.minecraft.core.QuartPos.fromBlock(z0 + z));
					dev.outercraft.worldgen.PlanetBiome biome = real.unwrapKey().map(key -> dev.outercraft.worldgen.PlanetBiome.byKey(key.identifier().toString())).orElse(null);
					int realId = chunk.getLevel().registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.BIOME).getId(real.value());
					summary[at + 7] = (biome == null ? 0 : biome.ordinal() + 1) | (realId >= 0 && realId < REAL_BIOMES - 1 ? realId + 1 : 0) << 20;

					// Under water, its floor.
					if (state.getBlock() instanceof net.minecraft.world.level.block.LiquidBlock) {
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

	/** Every tick: sends what players are near, makes chunks never made, and every so often writes summaries out. */
	public static void tick(MinecraftServer server) {
		ServerLevel level = server.overworld();

		if (folder == null || !UniverseDimension.is(level)) {
			return;
		}

		if (server.getTickCount() % EVERY == 0) {
			TO_MAKE.clear();

			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				if (player.level() == level) {
					long now = player.chunkPosition().pack();
					Long before = WHERE.put(player.getUUID(), now);

					if (before == null || Math.max(Math.abs(ChunkPos.getX(before) - ChunkPos.getX(now)), Math.abs(ChunkPos.getZ(before) - ChunkPos.getZ(now))) > 2) {
						quietUntil = server.getTickCount() + QUIET;
					}

					send(level, player);
				}
			}
		}

		while (MAKING_NOW.size() < MAKING && !TO_MAKE.isEmpty() && server.getTickCount() >= quietUntil && server.getAverageTickTimeNanos() < SPARE_NANOS
				&& level.getChunkSource().getPendingTasksCount() < BUSY) {
			long chunk = TO_MAKE.removeFirst();

			if (MAKING_NOW.add(chunk)) {
				made++;
				level.getChunkSource().getChunkFuture(ChunkPos.getX(chunk), ChunkPos.getZ(chunk), ChunkStatus.FULL, true)
						.whenComplete((result, error) -> server.execute(() -> MAKING_NOW.remove(chunk)));
			}
		}

		if (server.getTickCount() % SAVE_EVERY == 0) {
			save();
		}
	}

	/**
	 * Sends a player the summaries round them they have not had (nearest first), and notes the chunks
	 * there never made: along their own face, and over its edges along the neighboring faces, the
	 * player's place folded over the edge onto each.
	 */
	private static void send(ServerLevel level, ServerPlayer player) {
		Universe universe = UniverseDimension.universe(level);
		Frame frame = universe.frameAt(player.getX(), player.getY(), player.getZ());

		if (frame == null || !frame.isFace()) {
			return;
		}

		BodySpec body = frame.body();
		int r = body.halfWidth(), reach = r + PlanetTerrain.of(body).maxRise() + 16;
		Map<Long, Integer> sent = SENT.computeIfAbsent(player.getUUID(), id -> new HashMap<>());
		List<Long> chunks = new ArrayList<>();
		List<int[]> summaries = new ArrayList<>();
		gather(frame.transform(), player.chunkPosition().x(), player.chunkPosition().z(), REACH, reach, sent, chunks, summaries);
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
			gather(map, (int) Math.floor((map.originX() + x) / 16), (int) Math.floor((map.originZ() + z) / 16), rings, reach, sent, chunks, summaries);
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
	private static void gather(FaceTransform face, int centerX, int centerZ, int rings, int reach, Map<Long, Integer> sent, List<Long> chunks, List<int[]> summaries) {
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
					int[] summary = summary(key);

					if (summary == null) {
						if (!MAKING_NOW.contains(key) && !TO_MAKE.contains(key) && TO_MAKE.size() < 4 * MAKING) {
							TO_MAKE.add(key);
						}

						continue;
					}

					int version = VERSIONS.getOrDefault(key, 0);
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

	/** Writes out the summaries changed since they last were. */
	public static void save() {
		if (folder == null) {
			return;
		}

		for (long region : REGIONS_CHANGED) {
			int rx = ChunkPos.getX(region), rz = ChunkPos.getZ(region);
			List<Long> chunks = new ArrayList<>();

			for (long chunk : SUMMARIES.keySet()) {
				if (region(chunk) == region) {
					chunks.add(chunk);
				}
			}

			try {
				Files.createDirectories(folder);
				Path file = file(region), temporary = folder.resolve(rx + "." + rz + ".tmp");

				try (OutputStream out = Files.newOutputStream(temporary); DataOutputStream data = new DataOutputStream(new GZIPOutputStream(out))) {
					data.writeInt(SIZE);
					data.writeInt(chunks.size());

					for (long chunk : chunks) {
						data.writeLong(chunk);

						for (int value : SUMMARIES.get(chunk)) {
							data.writeInt(value);
						}
					}
				}

				Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException e) {
				OuterCraft.LOGGER.warn("Could not save the far ground's summaries of region {}, {}", rx, rz, e);
			}
		}

		REGIONS_CHANGED.clear();
	}

	private static Path file(long region) {
		return folder.resolve(ChunkPos.getX(region) + "." + ChunkPos.getZ(region) + ".bin");
	}

	private static void read(long region) {
		if (folder == null) {
			return;
		}

		Path file = file(region);

		if (!Files.exists(file)) {
			return;
		}

		try (InputStream in = Files.newInputStream(file); DataInputStream data = new DataInputStream(new GZIPInputStream(in))) {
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

				SUMMARIES.putIfAbsent(chunk, summary);
			}
		} catch (IOException e) {
			OuterCraft.LOGGER.warn("Could not read the far ground's summaries from {}", file, e);
		}
	}
}
