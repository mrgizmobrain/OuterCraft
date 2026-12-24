package dev.outercraft.client.render;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;

import dev.outercraft.client.render.seam.FoldedFaces;

/**
 * Which sections of the loaded chunks the game has built, and so draws wherever they are in sight: the far ground is left out
 * there, and nowhere else (2026-12-23). Until then it was left out over a chunk as soon as the chunk could be built, and
 * until it was, some moments later when many came at once (after crossing an edge, joining, turning round), there was a hole.
 *
 * <p>Sodium tells of each section as its state changes (see RenderSectionManagerMixin). With the game's own renderer it is
 * not known, and the old rule stands. Only on the render thread.
 */
public final class DrawnSections {
	/** Whether it is known which sections are built. */
	public static final boolean KNOWN = FoldedFaces.SODIUM;

	/** A chunk's built sections, a bit each from the bottom up. */
	private static final class Column {
		/** Those built, all-air ones too. */
		final long[] built;
		/** Of them, those with anything to draw. */
		final long[] solid;
		int count;
		/** The lowest and the highest section with the top of its ground (the first block from above, water or leaves too) in it, once measured. */
		int groundLow, groundHigh = -1;

		Column(int sections) {
			built = new long[(sections + 63) / 64];
			solid = new long[built.length];
		}
	}

	private static final Long2ObjectOpenHashMap<Column> COLUMNS = new Long2ObjectOpenHashMap<>();
	private static int version = 1, removals;
	/** Squares of so many chunks a side ({@code 1 <<} this), and the version when anything in each last changed. */
	private static final int AREA = 4;
	private static final Long2IntOpenHashMap AREAS = new Long2IntOpenHashMap();

	private DrawnSections() {
	}

	/**
	 * A section has been built, or let go of.
	 *
	 * @param sectionY counted as the game counts them (0 from height 0 up)
	 * @param built whether its blocks are now drawn where they are in sight
	 * @param solid whether there is anything in it to draw
	 */
	public static void set(int sectionX, int sectionY, int sectionZ, boolean built, boolean solid) {
		ClientLevel level = Minecraft.getInstance().level;

		if (level == null) {
			return;
		}

		int index = sectionY - level.getMinSectionY(), sections = level.getSectionsCount();

		if (index < 0 || index >= sections) {
			return;
		}

		long key = ChunkPos.pack(sectionX, sectionZ), bit = 1L << (index & 63);
		int word = index >> 6;
		Column column = COLUMNS.get(key);

		if (column == null) {
			if (!built) {
				return;
			}

			column = new Column(sections);
			COLUMNS.put(key, column);
		}

		boolean was = (column.built[word] & bit) != 0, wasSolid = (column.solid[word] & bit) != 0;
		// (Its ground may have changed with it: measured again when next asked for.)
		column.groundHigh = -1;

		if (was == built && wasSolid == (built && solid)) {
			return;
		}

		AREAS.put(ChunkPos.pack(sectionX >> AREA, sectionZ >> AREA), ++version);

		if (built) {
			column.built[word] |= bit;
			column.solid[word] = solid ? column.solid[word] | bit : column.solid[word] & ~bit;
			column.count += was ? 0 : 1;
		} else {
			removals++;
			column.built[word] &= ~bit;
			column.solid[word] &= ~bit;

			if (--column.count == 0) {
				COLUMNS.remove(key);
			}
		}
	}

	/** The renderer has let go of everything. */
	public static void forget() {
		COLUMNS.clear();
		version++;
		AREAS.keySet().forEach(area -> AREAS.put(area, version));
		removals++;
	}

	/** Changes with every section built or let go of. */
	static int version() {
		return version;
	}

	/** The version when anything last changed among these chunks (x0 to x1 and z0 to z1, and some round them): 0 if nothing ever was built there. */
	static int versionIn(int x0, int z0, int x1, int z1) {
		int last = 0;

		for (int x = x0 >> AREA; x <= x1 >> AREA; x++) {
			for (int z = z0 >> AREA; z <= z1 >> AREA; z++) {
				last = Math.max(last, AREAS.get(ChunkPos.pack(x, z)));
			}
		}

		return last;
	}

	/** Changes with every section let go of. */
	static int removals() {
		return removals;
	}

	/** Which of 32 sections of a chunk are built, a bit each: the {@code row}th 32 of them from the bottom. */
	static int bits(int chunkX, int chunkZ, int row) {
		Column column = COLUMNS.get(ChunkPos.pack(chunkX, chunkZ));
		return column == null || row >> 1 >= column.built.length ? 0 : (int) (column.built[row >> 1] >>> (row & 1) * 32);
	}

	/**
	 * Whether all of a chunk's ground is built: every section with the top of any of its columns in it.
	 *
	 * @param pastEdge whether it lies past its face's edge, where the server sends only what has blocks and what is beside it (see
	 *     {@code BlockColumns}): there one with no blocks, or not there at all, has no ground to wait for
	 */
	static boolean groundBuilt(int chunkX, int chunkZ, boolean pastEdge) {
		Column column = measured(chunkX, chunkZ);

		if (column != null) {
			return all(column.built, column.groundLow, column.groundHigh);
		}

		ClientLevel level = Minecraft.getInstance().level;
		return pastEdge && level != null && (!(level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) instanceof LevelChunk chunk)
				|| chunk.getHighestFilledSectionIndex() < 0);
	}

	/**
	 * Whether the game draws a chunk's ground, as far as one can say of a whole chunk: some of it is built. (What of it is
	 * hidden from the camera, the far side of a hill, may never be.)
	 */
	static boolean groundDrawn(int chunkX, int chunkZ) {
		Column column = measured(chunkX, chunkZ);
		return column != null && any(column.solid, column.groundLow, column.groundHigh);
	}

	static boolean all(long[] bits, int low, int high) {
		for (int i = low; i <= high; i++) {
			if ((bits[i >> 6] >>> (i & 63) & 1) == 0) {
				return false;
			}
		}

		return true;
	}

	static boolean any(long[] bits, int low, int high) {
		for (int i = low; i <= high; i++) {
			if ((bits[i >> 6] >>> (i & 63) & 1) != 0) {
				return true;
			}
		}

		return false;
	}

	/** A chunk with sections built, its ground measured; null for one with none. */
	private static @Nullable Column measured(int chunkX, int chunkZ) {
		Column column = COLUMNS.get(ChunkPos.pack(chunkX, chunkZ));

		if (column == null || column.groundHigh >= 0) {
			return column;
		}

		ClientLevel level = Minecraft.getInstance().level;

		if (level == null || !(level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) instanceof LevelChunk chunk)) {
			return null;
		}

		int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;

		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
				low = Math.min(low, top);
				high = Math.max(high, top);
			}
		}

		// (A column with nothing in it at all is at the bottom of the world, or just under it.)
		int last = column.built.length * 64 - 1, min = level.getMinSectionY();
		column.groundLow = Math.clamp((low >> 4) - min, 0, last);
		column.groundHigh = Math.clamp((high >> 4) - min, column.groundLow, last);
		return column;
	}
}
