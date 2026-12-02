package dev.outercraft.client.render;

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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.LevelResource;

import dev.outercraft.OuterCraft;
import dev.outercraft.lod.GroundPatch;
import dev.outercraft.lod.RealGround;
import dev.outercraft.lod.RealGroundPayload;

/**
 * What the server has said planets' chunks really look like from afar (see {@link RealGround}), for
 * the far ground's patches. Kept on disk too, for each world (in the game's folder, under
 * {@code outercraft/far_ground}), so that coming back the far ground is as detailed at once as it was
 * when left; the server sends it all again anyway, and what it sends wins. Read from the far ground's
 * worker threads.
 */
public final class KnownGround implements GroundPatch.Known {
	static final KnownGround INSTANCE = new KnownGround();

	/** Chunks a side in each file. */
	private static final int REGION = 32;
	/** What has been heard is written out this often, in milliseconds, and when the world is left. */
	private static final long SAVE_EVERY = 60_000;

	private final Map<Long, int[]> chunks = new ConcurrentHashMap<>();
	private final Set<Long> regionsRead = ConcurrentHashMap.newKeySet();
	private final Set<Long> regionsChanged = ConcurrentHashMap.newKeySet();
	private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "OuterCraft far ground cache");
		thread.setDaemon(true);
		return thread;
	});
	private volatile @Nullable Path folder;
	private long savedAt;

	/** For tests: how many chunks have been heard of (or read from disk). */
	public static int heard() {
		return INSTANCE.chunks.size();
	}

	/** For tests: the chunks heard of. */
	public static Set<Long> heardChunks() {
		return Set.copyOf(INSTANCE.chunks.keySet());
	}

	/** For tests: writes out what has been heard now, and says where it went. */
	public static @Nullable Path saveNow() {
		INSTANCE.save(true);
		return INSTANCE.folder;
	}

	private KnownGround() {
	}

	@Override
	public int @Nullable [] chunk(long pos) {
		long region = region(pos);

		if (folder != null && regionsRead.add(region)) {
			read(region);
		}

		return chunks.get(pos);
	}

	/** Joined a world: what was kept of it on disk is read as it is wanted. Render thread. */
	public static void joined(Minecraft minecraft) {
		forget();
		INSTANCE.folder = minecraft.gameDirectory.toPath().resolve("outercraft").resolve("far_ground").resolve(worldName(minecraft));
		INSTANCE.savedAt = System.currentTimeMillis();
	}

	/** A name for the world being played, for its folder: the save's folder for one played here, else the server's address. */
	private static String worldName(Minecraft minecraft) {
		MinecraftServer local = minecraft.getSingleplayerServer();
		ServerData remote = minecraft.getCurrentServer();
		Path save = local == null ? null : local.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName();
		String name = save != null ? "local-" + save : remote != null ? "server-" + remote.ip : "unknown";
		return name.replaceAll("[^A-Za-z0-9._-]", "_");
	}

	/** The server has sent some chunks' summaries. Render thread. */
	public static void heard(RealGroundPayload payload) {
		for (int k = 0; k < payload.chunks().length; k++) {
			long chunk = payload.chunks()[k];
			// Read what is on disk for its region first, so that it does not overwrite what was just heard.
			INSTANCE.chunk(chunk);
			INSTANCE.chunks.put(chunk, payload.summaries()[k]);
			INSTANCE.regionsChanged.add(region(chunk));
		}

		GroundRings.heardReal(payload.chunks());

		if (System.currentTimeMillis() - INSTANCE.savedAt > SAVE_EVERY) {
			INSTANCE.savedAt = System.currentTimeMillis();
			INSTANCE.save(false);
		}
	}

	/** Left the world: what was heard is written out, and forgotten here. */
	public static void forget() {
		INSTANCE.save(true);
		INSTANCE.chunks.clear();
		INSTANCE.regionsRead.clear();
		INSTANCE.folder = null;
	}

	private static long region(long chunk) {
		return ChunkPos.pack(Math.floorDiv(ChunkPos.getX(chunk), REGION), Math.floorDiv(ChunkPos.getZ(chunk), REGION));
	}

	/** Writes out the regions changed since they last were (off the render thread, unless leaving, when it waits for it). */
	private void save(boolean wait) {
		Path to = folder;

		if (to == null || regionsChanged.isEmpty()) {
			return;
		}

		// What to write, taken now: the chunks of each changed region.
		Map<Long, List<long[]>> keys = new HashMap<>();
		Map<Long, List<int[]>> values = new HashMap<>();

		for (long region : regionsChanged) {
			keys.put(region, new ArrayList<>());
			values.put(region, new ArrayList<>());
		}

		regionsChanged.clear();
		chunks.forEach((chunk, summary) -> {
			List<long[]> regionKeys = keys.get(region(chunk));

			if (regionKeys != null) {
				regionKeys.add(new long[] {chunk});
				values.get(region(chunk)).add(summary);
			}
		});

		var writing = WRITER.submit(() -> keys.forEach((region, regionKeys) -> write(to, region, regionKeys, values.get(region))));

		if (wait) {
			try {
				writing.get();
			} catch (Exception e) {
				OuterCraft.LOGGER.warn("Could not keep the far ground on disk", e);
			}
		}
	}

	private static void write(Path folder, long region, List<long[]> keys, List<int[]> values) {
		try {
			Files.createDirectories(folder);
			Path file = file(folder, region), temporary = file.resolveSibling(file.getFileName() + ".tmp");

			try (OutputStream out = Files.newOutputStream(temporary); DataOutputStream data = new DataOutputStream(new GZIPOutputStream(out))) {
				data.writeInt(RealGround.SIZE);
				data.writeInt(keys.size());

				for (int k = 0; k < keys.size(); k++) {
					data.writeLong(keys.get(k)[0]);

					for (int value : values.get(k)) {
						data.writeInt(value);
					}
				}
			}

			Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			OuterCraft.LOGGER.warn("Could not keep the far ground on disk", e);
		}
	}

	private static Path file(Path folder, long region) {
		return folder.resolve(ChunkPos.getX(region) + "." + ChunkPos.getZ(region) + ".bin");
	}

	private void read(long region) {
		Path from = folder;

		if (from == null) {
			return;
		}

		Path file = file(from, region);

		if (!Files.exists(file)) {
			return;
		}

		try (InputStream in = Files.newInputStream(file); DataInputStream data = new DataInputStream(new GZIPInputStream(in))) {
			if (data.readInt() != RealGround.SIZE) {
				return;
			}

			int count = data.readInt();

			for (int k = 0; k < count; k++) {
				long chunk = data.readLong();
				int[] summary = new int[RealGround.SIZE];

				for (int v = 0; v < summary.length; v++) {
					summary[v] = data.readInt();
				}

				chunks.putIfAbsent(chunk, summary);
			}
		} catch (IOException e) {
			OuterCraft.LOGGER.warn("Could not read the far ground kept in {}", file, e);
		}
	}
}
