package dev.outercraft.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

class ChunkOrderTest {
	/** As far out as the world's border goes, both ways, and where a world's faces' plots are (some 21 million blocks out). */
	private static final int[] CHUNKS = {0, 1, -1, 15, -16, 1_323_148, -1_323_130, 1_048_576, -1_048_577, 1_874_999, -1_875_000};

	@Test
	void chunksAndQuadsComeBackAsTheyWent() {
		for (int x : CHUNKS) {
			for (int z : CHUNKS) {
				for (int q : new int[] {0, 1, 4095, (1 << ChunkOrder.QUAD_BITS) - 1}) {
					long key = ChunkOrder.key(x, z, q);
					assertEquals(x, ChunkOrder.chunkX(key), "x of " + x + ", " + z + ", " + q);
					assertEquals(z, ChunkOrder.chunkZ(key), "z of " + x + ", " + z + ", " + q);
					assertEquals(q, ChunkOrder.quad(key), "quad of " + x + ", " + z + ", " + q);
				}
			}
		}
	}

	@Test
	void sortsByChunkThenQuad() {
		long[] keys = {ChunkOrder.key(1_323_148, 5, 9), ChunkOrder.key(1_323_148, 4, 700), ChunkOrder.key(1_323_147, 1_323_150, 3), ChunkOrder.key(1_323_148, 5, 2)};
		long[] sorted = keys.clone();
		Arrays.sort(sorted);
		assertEquals(keys[2], sorted[0]);
		assertEquals(keys[1], sorted[1]);
		assertEquals(keys[3], sorted[2]);
		assertEquals(keys[0], sorted[3]);
		assertTrue(ChunkOrder.chunk(keys[0]) == ChunkOrder.chunk(keys[3]) && ChunkOrder.chunk(keys[0]) != ChunkOrder.chunk(keys[1]));
	}
}
