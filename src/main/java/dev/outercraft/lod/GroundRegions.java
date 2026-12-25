package dev.outercraft.lod;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.level.ChunkPos;

import dev.outercraft.OuterCraft;

/**
 * Summaries of planets' chunks (see {@link RealGround}), in memory and on disk: the server's of every chunk it has made, or a
 * client's of those it has been told of. On disk in files of {@link #SIDE} chunks a side, each read when a chunk in it is first
 * asked for, and written out again when one has changed. What nobody has asked for in a while is let go of from memory (a planet
 * walked all round has some 60 MB of them), and read again when wanted.
 *
 * <p>Any thread may use it. A summary put in is never changed in place.
 */
public final class GroundRegions {
	/** Chunks a side in each file. */
	static final int SIDE = 32;
	/**
	 * What a file starts with: this, then how many numbers a summary has, for summaries packed as they are sent (each number as it
	 * differs from the last column's, mostly a byte). Files from before 2026-12-23 start with how many numbers a summary has, and have
	 * them plain: some four times as much to read and write. (A summary had fewer numbers until 2026-12-25: {@link RealGround#widened}.)
	 */
	private static final int PACKED = 0x0C6F_0002;
	/** The most bytes a number takes packed. */
	private static final int MOST_BYTES = 5;
	/** A region is kept in memory until it has not been asked for in this many saves (each about a minute). */
	static final int KEPT = 3;

	private static final class Region {
		final long pos;
		final AtomicReferenceArray<int[]> chunks = new AtomicReferenceArray<>(SIDE * SIDE);
		/** Whether its file has been read (or it had none); whether it is to be, in the background; whether it is to be written out; and whether that failed, so that it is only here. */
		volatile boolean read, asked, changed, unwritten;
		/** The save it was last asked for in (see {@link #saves}). */
		volatile int used;

		Region(long pos) {
			this.pos = pos;
		}
	}

	private final Path folder;
	private final ExecutorService files;
	private final Map<Long, Region> regions = new ConcurrentHashMap<>();
	/** How many times it has been saved. */
	private volatile int saves;

	/**
	 * @param folder where its files are
	 * @param files  what reads and writes them in the background, one at a time (see {@link #thread})
	 */
	public GroundRegions(Path folder, ExecutorService files) {
		this.folder = folder;
		this.files = files;
	}

	/** One thread that reads and writes files in the background. */
	public static ExecutorService thread(String name) {
		return Executors.newSingleThreadExecutor(task -> {
			Thread thread = new Thread(task, name);
			thread.setDaemon(true);
			return thread;
		});
	}

	public Path folder() {
		return folder;
	}

	private Region region(long chunk) {
		Region region = regions.computeIfAbsent(regionOf(chunk), Region::new);

		// (Asked for all the time, by many threads: only written when it says something new.)
		if (region.used != saves) {
			region.used = saves;
		}

		return region;
	}

	private static long regionOf(long chunk) {
		return ChunkPos.pack(ChunkPos.getX(chunk) >> 5, ChunkPos.getZ(chunk) >> 5);
	}

	private static int place(long chunk) {
		return (ChunkPos.getX(chunk) & SIDE - 1) * SIDE + (ChunkPos.getZ(chunk) & SIDE - 1);
	}

	/** A chunk's summary, null for none; its region's file is read first if it has not been (whoever else asks for it meanwhile waits). */
	public int @Nullable [] ask(long chunk) {
		Region region = region(chunk);
		read(region);
		return region.chunks.get(place(chunk));
	}

	/** A chunk's summary, null for none known by now: see {@link #ready}. */
	public int @Nullable [] now(long chunk) {
		return region(chunk).chunks.get(place(chunk));
	}

	/** Whether what is on disk round a chunk has been read. If not, it is being read in the background from now on. */
	public boolean ready(long chunk) {
		Region region = region(chunk);

		if (!region.read && !region.asked) {
			region.asked = true;
			files.execute(() -> read(region));
		}

		return region.read;
	}

	/** Puts in a chunk's summary, in place of any it had. */
	public void put(long chunk, int[] summary) {
		// (In one go, so that the region isn't let go of just then.)
		regions.compute(regionOf(chunk), (pos, there) -> {
			Region region = there == null ? new Region(pos) : there;
			region.chunks.set(place(chunk), summary);
			region.changed = true;
			region.used = saves;
			return region;
		});
	}

	/** The chunks it has summaries of, as far as is known now. */
	public Set<Long> chunks() {
		Set<Long> chunks = new HashSet<>();

		for (Region region : regions.values()) {
			for (int place = 0; place < SIDE * SIDE; place++) {
				if (region.chunks.get(place) != null) {
					chunks.add(chunk(region, place));
				}
			}
		}

		return chunks;
	}

	private static long chunk(Region region, int place) {
		return ChunkPos.pack(ChunkPos.getX(region.pos) * SIDE + place / SIDE, ChunkPos.getZ(region.pos) * SIDE + place % SIDE);
	}

	/** Writes out the regions changed since they last were, in the background, and lets go of those nobody asks for any more. */
	public void save() {
		saves++;

		for (Region region : regions.values()) {
			if (region.changed || region.unwritten) {
				region.changed = false;
				files.execute(() -> write(region));
			}
		}

		// (On the thread that writes, so that all of them are on disk by then.)
		files.execute(this::letGo);
	}

	private void letGo() {
		for (Long pos : regions.keySet()) {
			regions.computeIfPresent(pos, (at, region) -> region.changed || region.unwritten || saves - region.used <= KEPT ? region : null);
		}
	}

	/** Waits until what is being read and written has been. */
	public void finish() {
		try {
			files.submit(() -> {
			}).get();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (ExecutionException e) {
			OuterCraft.LOGGER.warn("Could not finish the far ground's files in {}", folder, e);
		}
	}

	private Path file(Region region) {
		return folder.resolve(ChunkPos.getX(region.pos) + "." + ChunkPos.getZ(region.pos) + ".bin");
	}

	/** Reads a region's file, if it has not been: summaries put in meanwhile are newer, and stay. */
	private void read(Region region) {
		if (region.read) {
			return;
		}

		synchronized (region) {
			if (region.read) {
				return;
			}

			Path file = file(region);

			if (Files.exists(file)) {
				try (InputStream in = new GZIPInputStream(Files.newInputStream(file), 1 << 16)) {
					read(region, in.readAllBytes());
				} catch (IOException | RuntimeException e) {
					OuterCraft.LOGGER.warn("Could not read the far ground's summaries from {}", file, e);
				}
			}

			region.read = true;
		}
	}

	private static void read(Region region, byte[] bytes) {
		ByteBuffer in = ByteBuffer.wrap(bytes);
		int first = in.getInt();
		boolean packed = first == PACKED;
		int numbers = packed ? in.getInt() : first, perColumn = numbers / 256;

		if (numbers != RealGround.SIZE && numbers != 256 * RealGround.PER_COLUMN_BEFORE) {
			return;
		}

		for (int k = in.getInt(); k > 0; k--) {
			long chunk = in.getLong();
			int[] summary = new int[numbers];

			if (packed) {
				in.position(unpack(bytes, in.position(), summary, perColumn));
			} else {
				in.asIntBuffer().get(summary);
				in.position(in.position() + 4 * summary.length);
			}

			region.chunks.compareAndSet(place(chunk), null, numbers == RealGround.SIZE ? summary : RealGround.widened(summary));
		}
	}

	private void write(Region region) {
		// (What its file has that was never asked for would be lost.)
		read(region);
		Path file = file(region), temporary = file.resolveSibling(file.getFileName() + ".tmp");

		try {
			Files.createDirectories(folder);

			try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(temporary), 1 << 16)) {
				ByteArrayOutputStream chunks = new ByteArrayOutputStream(1 << 20);
				byte[] bytes = new byte[RealGround.SIZE * MOST_BYTES];
				int count = 0;

				for (int place = 0; place < SIDE * SIDE; place++) {
					int[] summary = region.chunks.get(place);

					if (summary != null) {
						chunks.write(ByteBuffer.allocate(8).putLong(chunk(region, place)).array());
						chunks.write(bytes, 0, pack(summary, bytes));
						count++;
					}
				}

				out.write(ByteBuffer.allocate(12).putInt(PACKED).putInt(RealGround.SIZE).putInt(count).array());
				chunks.writeTo(out);
			}

			replace(temporary, file);
			region.unwritten = false;
		} catch (IOException | RuntimeException e) {
			// (Tried again at each save, and told of once.)
			if (!region.unwritten) {
				OuterCraft.LOGGER.warn("Could not save the far ground's summaries in {}", file, e);
			}

			region.unwritten = true;
		}
	}

	/** Puts a file in another's place. On Windows not while that one is being read: tried again a few times. */
	private static void replace(Path from, Path to) throws IOException {
		for (int attempt = 0; ; attempt++) {
			try {
				Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
				return;
			} catch (AccessDeniedException e) {
				if (attempt >= 4) {
					throw e;
				}

				try {
					Thread.sleep(20L << attempt);
				} catch (InterruptedException stop) {
					Thread.currentThread().interrupt();
					throw e;
				}
			}
		}
	}

	/** A summary's numbers, each as it differs from the same one of the column before, in as few bytes as it takes; how many bytes that was. */
	static int pack(int[] summary, byte[] out) {
		int at = 0;

		for (int v = 0; v < summary.length; v++) {
			int value = summary[v] - (v >= RealGround.PER_COLUMN ? summary[v - RealGround.PER_COLUMN] : 0);
			value = value << 1 ^ value >> 31;

			while ((value & ~0x7F) != 0) {
				out[at++] = (byte) (value | 0x80);
				value >>>= 7;
			}

			out[at++] = (byte) value;
		}

		return at;
	}

	/** What {@link #pack} packed, from a place in some bytes on, at so many numbers a column; the place after it. */
	static int unpack(byte[] in, int from, int[] summary, int perColumn) {
		int at = from;

		for (int v = 0; v < summary.length; v++) {
			int next = in[at++], value = next & 0x7F;

			for (int shift = 7; next < 0; shift += 7) {
				next = in[at++];
				value |= (next & 0x7F) << shift;
			}

			summary[v] = (value >>> 1 ^ -(value & 1)) + (v >= perColumn ? summary[v - perColumn] : 0);
		}

		return at;
	}
}
