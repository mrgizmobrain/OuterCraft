package dev.outercraft.environment;

/**
 * How a cell of a cloud layer that isn't full of cloud is drawn (asked for on 2026-12-23: such cells, half as see-through, came out
 * nearly black over space with a shader pack, and as small boxes in square holes once they were small boxes): a box that holds as
 * much of the cell as there is cloud in it, drawn back from the sides where there is less, and flush with its neighbors where there
 * is cloud. So a cloud grows and shrinks at its rim, and what thins inside one sinks in from above instead of opening a hole.
 */
public final class CloudRims {
	/** Cells holding less cloud than this are left out, and ones holding more than this are whole. */
	public static final float THINNEST = 0.02f, WHOLE = 0.98f;
	/**
	 * Toward a neighbor that holds this much or more a cell isn't drawn back at all: two side by side that were both nearly full drew back from each other,
	 * and light came in through the slits between them (seen from under clouds, most of all with shader packs, on 2026-12-26).
	 */
	private static final float JOINED = 0.35f;

	private CloudRims() {
	}

	/**
	 * @param cover how much of the cell is cloud, 0 to 1
	 * @param around how much of its neighbors are: toward +x, -x, +z and -z
	 * @param out gets how far in from those four sides its box is, in cells, and how thick it is, against a whole one
	 */
	public static void box(float cover, float[] around, float[] out) {
		float right = free(around[0]), left = free(around[1]), far = free(around[2]), near = free(around[3]);
		float x = Math.min(right + left, 1), z = Math.min(far + near, 1), open = Math.max(x + z, 1);
		// Of the two ways, along the one that is open, or by halves; and the less it is open at all, the more from above.
		float inX = 1 - (float) Math.pow(cover, x / open), inZ = 1 - (float) Math.pow(cover, z / open);
		out[0] = right + left <= 0 ? 0 : inX * right / (right + left);
		out[1] = right + left <= 0 ? 0 : inX * left / (right + left);
		out[2] = far + near <= 0 ? 0 : inZ * far / (far + near);
		out[3] = far + near <= 0 ? 0 : inZ * near / (far + near);
		out[4] = (float) Math.pow(cover, 1 - Math.min(x + z, 1) / 2);
	}

	/** How open a side is, by how much of the neighbor there is cloud. */
	private static float free(float cover) {
		float part = Math.clamp(cover / JOINED, 0, 1);
		return 1 - part * part * (3 - 2 * part);
	}
}
