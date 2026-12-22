package dev.outercraft.lod;

/**
 * The far ground's quads sorted by chunk (for drawing it chunk by chunk, leaving out the chunks drawn with real
 * blocks): a chunk's x and z and the quad's number, packed into one number that sorts by chunk. The chunk's x and z
 * have 22 bits each, from -2,097,152, as far as the world's border; the quad's number the 20 bits left. (The z had
 * 21 until 2026-12-20, too few past a million chunks out, where the faces' plots of a world are: it ran over into
 * the x, so no chunk matched the ones drawn with real blocks, and the neighboring faces' far ground stood among
 * them, "a tree that doesn't exist, right over the edge".)
 */
public final class ChunkOrder {
	private ChunkOrder() {
	}

	private static final long OFFSET = 1L << 21;
	private static final int CHUNK_BITS = 22;
	/** Quads a patch can have, at most: 2 to the 20th. */
	public static final int QUAD_BITS = 20;

	public static long key(long chunkX, long chunkZ, int quad) {
		return (chunkX + OFFSET) << (CHUNK_BITS + QUAD_BITS) | (chunkZ + OFFSET) << QUAD_BITS | quad;
	}

	/** The chunk alone (x and z), for telling where one chunk's quads end. */
	public static long chunk(long key) {
		return key >>> QUAD_BITS;
	}

	public static int quad(long key) {
		return (int) (key & ((1 << QUAD_BITS) - 1));
	}

	public static int chunkX(long key) {
		return (int) ((chunk(key) >>> CHUNK_BITS) - OFFSET);
	}

	public static int chunkZ(long key) {
		return (int) ((chunk(key) & ((1L << CHUNK_BITS) - 1)) - OFFSET);
	}
}
