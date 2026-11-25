package dev.outercraft.lod;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * The rules for what of a planet's changed ground shows on its far model ({@link BodyLod}), apart
 * from the game (see {@link FarGround} for where the changes come from).
 *
 * <p>A column of the ground has changed when its top has moved up or down by {@link #MOVED} blocks or
 * more, or is a different color seen from above. Only big changes show: a change shows only where it
 * covers at least {@link #SHARE} of a patch of ground some {@link #PATCH} blocks across, so big builds,
 * cleared forests and new lakes show from afar, and a small house does not.
 */
public final class FarChanges {
	/** A column whose top has moved this far or more has changed. */
	public static final int MOVED = 2;
	/** Changes are measured over patches of ground at least this many blocks across. */
	public static final int PATCH = 16;
	/** A patch's changes show only where they cover at least this share of it. */
	public static final double SHARE = 0.4;

	private FarChanges() {
	}

	/** A column's top, as kept: its height and the id of its color seen from above. */
	public static int column(int top, int colorId) {
		return top << 8 | colorId & 0xFF;
	}

	public static int top(int column) {
		return column >> 8;
	}

	public static int colorId(int column) {
		return column & 0xFF;
	}

	/** Whether a column has changed: its top moved far enough, or a different color, or its ground (leaves aside) moved far enough. */
	public static boolean changed(int before, int groundBefore, int now, int groundNow) {
		return Math.abs(top(now) - top(before)) >= MOVED || colorId(now) != colorId(before) || Math.abs(groundNow - groundBefore) >= MOVED;
	}

	/** A tile of a face of a body's detailed model, as kept with what changed in it: which face (its ordinal), and the tile's place along the face. */
	public static int tile(int face, int i, int j) {
		return face << 14 | i << 7 | j;
	}

	/** The same, with the body's index too. */
	public static int tile(int body, int face, int i, int j) {
		return body << 17 | tile(face, i, j);
	}

	public static int bodyOf(int key) {
		return key >>> 17;
	}

	/** The tile, without its body. */
	public static int tileOf(int key) {
		return key & 0x1FFFF;
	}

	static int faceOf(int tile) {
		return tile >> 14 & 7;
	}

	static int iOf(int tile) {
		return tile >> 7 & 127;
	}

	static int jOf(int tile) {
		return tile & 127;
	}

	/**
	 * What is to be drawn of a body's changes, as {@link BodyLod#patched} takes them: for each changed
	 * tile in a patch changed enough to show, its index in the model, its color now (as the average of
	 * its changed columns, the alpha how much of the tile has changed) and how far its ground has moved,
	 * in order of the tiles.
	 *
	 * @param tiles what has changed in each tile (keyed by {@link #tile(int, int, int)}): how many columns, the sums of their red, green and blue, and of how far their ground moved
	 */
	public static int[] shown(int halfWidth, Map<Integer, int[]> tiles) {
		int tile = BodyLod.tileSize(halfWidth, BodyLod.DETAILED), n = 2 * halfWidth / tile;
		// A patch is so many tiles each way.
		int g = Math.max(1, Math.ceilDiv(PATCH, tile));
		Map<Integer, Integer> patches = new HashMap<>();

		for (Map.Entry<Integer, int[]> entry : tiles.entrySet()) {
			int key = entry.getKey();
			patches.merge(tile(faceOf(key), iOf(key) / g, jOf(key) / g), entry.getValue()[0], Integer::sum);
		}

		int[] keys = tiles.keySet().stream().mapToInt(Integer::intValue).sorted().toArray();
		int[] shown = new int[keys.length * 3];
		int count = 0;

		for (int key : keys) {
			int[] change = tiles.get(key);
			int face = faceOf(key), i = iOf(key), j = jOf(key), pi = i / g, pj = j / g;

			if (change[0] <= 0 || i >= n || j >= n) {
				continue;
			}

			// The last patch along a face may be cut short by its edge.
			int wide = Math.min(n, (pi + 1) * g) - pi * g, deep = Math.min(n, (pj + 1) * g) - pj * g;

			if (patches.get(tile(face, pi, pj)) < SHARE * wide * deep * tile * tile) {
				continue;
			}

			int columns = change[0];
			int share = (int) Math.round(255 * Math.min(1, columns / (double) (tile * tile)));
			shown[count++] = (face * n + i) * n + j;
			shown[count++] = share << 24 | Math.clamp(change[1] / columns, 0, 255) << 16 | Math.clamp(change[2] / columns, 0, 255) << 8 | Math.clamp(change[3] / columns, 0, 255);
			shown[count++] = Math.round(change[4] / (float) columns);
		}

		return Arrays.copyOf(shown, count);
	}
}
