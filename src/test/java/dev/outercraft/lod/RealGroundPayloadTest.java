package dev.outercraft.lod;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.Bootstrap;

class RealGroundPayloadTest {
	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	/** A summary like a real chunk's: neighboring columns mostly alike, with heights below the surface, big block ids and biomes. */
	private static int[] summary(Random random) {
		int[] summary = new int[RealGround.SIZE];
		int ground = random.nextInt(40) - 20;

		for (int column = 0; column < 256; column++) {
			int at = column * RealGround.PER_COLUMN;
			ground += random.nextInt(3) - 1;
			summary[at] = ground;
			summary[at + 1] = random.nextInt(8) == 0 ? 27_000 + random.nextInt(500) : 9;
			summary[at + 2] = random.nextInt(4) == 0 ? ground + 3 : 0;
			summary[at + 3] = summary[at + 2] == 0 ? 0 : ground + 8;
			summary[at + 4] = summary[at + 2] == 0 ? 0 : 412;
			summary[at + 5] = ground - 6;
			summary[at + 6] = 1;
			// The biome as OuterCraft and the game have it, and a glow now and then, as RealGround packs them.
			summary[at + 7] = 3 | (random.nextInt(30) == 0 ? 14 : 0) << 16 | 173 << 20;
			summary[at + 8] = random.nextInt(10) == 0 ? 120 : 0;
		}

		return summary;
	}

	@Test
	void summariesComeThroughAsSent() {
		Random random = new Random(7);
		long[] chunks = {0, -1, Long.MAX_VALUE, 123_456_789_012L};
		int[][] summaries = new int[chunks.length][];

		for (int k = 0; k < chunks.length; k++) {
			summaries[k] = summary(random);
		}

		// Extremes too.
		summaries[3][0] = Integer.MIN_VALUE;
		summaries[3][RealGround.PER_COLUMN] = Integer.MAX_VALUE;
		summaries[3][RealGround.SIZE - 1] = -1;

		FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
		RealGroundPayload.CODEC.encode(buf, new RealGroundPayload(chunks, summaries));
		int bytes = buf.readableBytes();
		RealGroundPayload received = RealGroundPayload.CODEC.decode(buf);

		assertArrayEquals(chunks, received.chunks());

		for (int k = 0; k < chunks.length; k++) {
			assertArrayEquals(summaries[k], received.summaries()[k], "summary " + k);
		}

		assertEquals(0, buf.readableBytes());
		// About a byte a number for chunks like these: under 3 KB a chunk (before 2026-12-19, about 4.5 KB).
		assertTrue(bytes < chunks.length * 3000, "bytes for " + chunks.length + " summaries: " + bytes);
	}
}
