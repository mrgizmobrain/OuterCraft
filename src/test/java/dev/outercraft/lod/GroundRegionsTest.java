package dev.outercraft.lod;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.zip.GZIPOutputStream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;

class GroundRegionsTest {
	private static final ExecutorService FILES = GroundRegions.thread("test files");

	@TempDir
	Path folder;

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@AfterAll
	static void stop() {
		FILES.shutdown();
	}

	/** Numbers like a chunk's, and now and then any at all. */
	private static int[] summary(Random random) {
		int[] summary = new int[RealGround.SIZE];
		int ground = random.nextInt(80) - 40;

		for (int v = 0; v < summary.length; v++) {
			summary[v] = random.nextInt(50) == 0 ? random.nextInt() : v % RealGround.PER_COLUMN == 0 ? ground += random.nextInt(3) - 1 : 173 << 20 | 3;
		}

		return summary;
	}

	@Test
	void whatIsPutInIsThereAgainWhenOpenedAgain() {
		Random random = new Random(3);
		Map<Long, int[]> chunks = new HashMap<>();
		GroundRegions regions = new GroundRegions(folder, FILES);

		for (int k = 0; k < 40; k++) {
			// Either side of a file's border, far out as the faces' maps are, and of either sign.
			chunks.put(ChunkPos.pack(1_310_720 + random.nextInt(40) - 20, -1_310_720 + random.nextInt(40) - 20), summary(random));
		}

		chunks.put(ChunkPos.pack(0, 0), summary(random));
		chunks.put(ChunkPos.pack(-1, -1), summary(random));
		chunks.forEach(regions::put);
		assertEquals(chunks.keySet(), regions.chunks());
		regions.save();
		regions.finish();

		GroundRegions again = new GroundRegions(folder, FILES);
		chunks.forEach((chunk, summary) -> assertArrayEquals(summary, again.ask(chunk)));
		assertEquals(chunks.keySet(), again.chunks());
		assertNull(again.ask(ChunkPos.pack(5, 5)));
		assertNull(again.ask(ChunkPos.pack(5000, 5)));
	}

	/** What is put in before a file has been read is newer than what is in it, and what else is in it is not lost. */
	@Test
	void whatIsPutInFirstIsNewer() {
		Random random = new Random(4);
		long one = ChunkPos.pack(3, 4), other = ChunkPos.pack(4, 4);
		int[] old = summary(random), kept = summary(random), now = summary(random);
		GroundRegions regions = new GroundRegions(folder, FILES);
		regions.put(one, old);
		regions.put(other, kept);
		regions.save();
		regions.finish();

		GroundRegions again = new GroundRegions(folder, FILES);
		again.put(one, now);
		assertArrayEquals(now, again.now(one));
		assertNull(again.now(other));
		again.save();
		again.finish();
		assertArrayEquals(now, again.ask(one));
		assertArrayEquals(kept, again.ask(other));

		GroundRegions third = new GroundRegions(folder, FILES);
		assertTrue(!third.ready(one));
		third.finish();
		assertTrue(third.ready(one));
		assertArrayEquals(now, third.now(one));
		assertArrayEquals(kept, third.now(other));
	}

	/** Files from before 2026-12-23, whose numbers are plain, are still read, and written the new way once something in them has changed. */
	@Test
	void olderFilesAreRead() throws IOException {
		Random random = new Random(5);
		long one = ChunkPos.pack(-40, 70), other = ChunkPos.pack(-50, 80);
		int[] first = summary(random), second = summary(random), changed = summary(random);
		Path file = folder.resolve("-2.2.bin");

		try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(file)))) {
			out.writeInt(RealGround.SIZE);
			out.writeInt(2);

			for (Map.Entry<Long, int[]> chunk : Map.of(one, first, other, second).entrySet()) {
				out.writeLong(chunk.getKey());

				for (int value : chunk.getValue()) {
					out.writeInt(value);
				}
			}
		}

		GroundRegions regions = new GroundRegions(folder, FILES);
		assertArrayEquals(first, regions.ask(one));
		assertArrayEquals(second, regions.ask(other));
		regions.put(one, changed);
		regions.save();
		regions.finish();

		GroundRegions again = new GroundRegions(folder, FILES);
		assertArrayEquals(changed, again.ask(one));
		assertArrayEquals(second, again.ask(other));
	}

	/** Files from before 2026-12-25, whose columns had a number fewer, are read as if nobody had looked at what stands on the ground. */
	@Test
	void filesWithShorterColumnsAreRead() throws IOException {
		Random random = new Random(11);
		long one = ChunkPos.pack(5, 6);
		int before = RealGround.PER_COLUMN_BEFORE;
		int[] numbers = new int[256 * before];

		for (int v = 0; v < numbers.length; v++) {
			numbers[v] = random.nextInt(4) == 0 ? random.nextInt() : random.nextInt(200) - 100;
		}

		try (DataOutputStream out = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(folder.resolve("0.0.bin"))))) {
			// (Packed, as they are since 2026-12-23: each as it differs from the column before.)
			out.writeInt(0x0C6F_0002);
			out.writeInt(numbers.length);
			out.writeInt(1);
			out.writeLong(one);

			for (int v = 0; v < numbers.length; v++) {
				int value = numbers[v] - (v >= before ? numbers[v - before] : 0);
				value = value << 1 ^ value >> 31;

				for (; (value & ~0x7F) != 0; value >>>= 7) {
					out.writeByte(value | 0x80);
				}

				out.writeByte(value);
			}
		}

		int[] read = new GroundRegions(folder, FILES).ask(one);

		for (int v = 0; v < numbers.length; v++) {
			assertEquals(numbers[v], read[v / before * RealGround.PER_COLUMN + v % before]);
		}

		for (int column = 0; column < 256; column++) {
			assertEquals(RealGround.NOT_SEEN, read[column * RealGround.PER_COLUMN + before]);
		}

		assertTrue(RealGround.isOld(read, false), "so that it is looked at again");
	}

	/** What nobody asks for goes from memory after some saves, and is there again when asked for; what is asked for stays, and so does what could not be written. */
	@Test
	void whatNobodyAsksForIsLetGoOf() throws IOException {
		Random random = new Random(7);
		long near = ChunkPos.pack(10, 10), far = ChunkPos.pack(1000, 10), empty = ChunkPos.pack(-1000, 10);
		int[] here = summary(random), there = summary(random);
		GroundRegions regions = new GroundRegions(folder, FILES);
		regions.put(near, here);
		regions.put(far, there);
		assertNull(regions.now(empty));

		for (int k = 0; k <= GroundRegions.KEPT + 1; k++) {
			assertEquals(k <= GroundRegions.KEPT ? Set.of(near, far) : Set.of(near), regions.chunks());
			assertArrayEquals(here, regions.now(near));
			regions.save();
			regions.finish();
		}

		assertArrayEquals(there, regions.ask(far));
		assertEquals(Set.of(near, far), regions.chunks());

		// A file where the folder should be: nothing can be written, so nothing is let go of.
		GroundRegions nowhere = new GroundRegions(folder.resolve("0.0.bin"), FILES);
		nowhere.put(far, there);

		for (int k = 0; k <= 2 * GroundRegions.KEPT; k++) {
			nowhere.save();
			nowhere.finish();
		}

		assertEquals(Set.of(far), nowhere.chunks());
	}

	/** Chunks put in while regions are let go of all the time: none is lost. */
	@Test
	void nothingIsLostWhileLettingGo() {
		GroundRegions regions = new GroundRegions(folder, FILES);
		int[][] summaries = new int[600][];
		Random random = new Random(8);

		for (int k = 0; k < summaries.length; k++) {
			summaries[k] = summary(random);
			regions.put(ChunkPos.pack(64 * (k % 12), k / 12), summaries[k]);
			regions.save();
		}

		regions.finish();

		for (int k = 0; k < summaries.length; k++) {
			assertArrayEquals(summaries[k], regions.ask(ChunkPos.pack(64 * (k % 12), k / 12)));
		}
	}

	/** A file cut short (the computer went off while it was written) gives what it still has, and stops nothing. */
	@Test
	void damagedFilesStopNothing() throws IOException {
		Random random = new Random(6);
		Set<Long> chunks = Set.of(ChunkPos.pack(1, 1), ChunkPos.pack(2, 1), ChunkPos.pack(3, 1));
		GroundRegions regions = new GroundRegions(folder, FILES);
		chunks.forEach(chunk -> regions.put(chunk, summary(random)));
		regions.save();
		regions.finish();
		Path file = folder.resolve("0.0.bin");
		byte[] whole = Files.readAllBytes(file);
		Files.write(file, Arrays.copyOf(whole, whole.length / 2));

		GroundRegions again = new GroundRegions(folder, FILES);
		long chunk = chunks.iterator().next();
		again.ask(chunk);
		int[] now = summary(random);
		again.put(chunk, now);
		again.save();
		again.finish();
		assertArrayEquals(now, new GroundRegions(folder, FILES).ask(chunk));

		Files.write(file, new byte[] {1, 2, 3});
		assertNull(new GroundRegions(folder, FILES).ask(chunk));
	}
}
