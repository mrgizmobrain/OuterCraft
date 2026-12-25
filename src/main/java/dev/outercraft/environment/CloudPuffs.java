package dev.outercraft.environment;

/**
 * What clouds are like up close, as pure math (asked for on 2026-12-24: from under them and among them they were flat slabs with
 * hard edges). Near the camera each cell of the layer (see {@link CloudShell}) is {@link #ACROSS} by {@link #ACROSS} columns, each
 * with a top and a bottom of its own: heaped up toward the middle of a cloud and in puffs, hanging a little under it, and thin and
 * raised at its rim. With distance all that sinks back into the plain slab, which is what is drawn farther off.
 */
public final class CloudPuffs {
	/** Columns along each side of a cell. */
	public static final int ACROSS = 3;
	/** From this far on (blocks) clouds are plain cells; nearer than {@link #FULL} they are all puffs. */
	public static final double REACH = 256;
	static final double FULL = 96;
	/** How much higher than a plain cell a cloud heaps up in its middle, and puffs on it; how far puffs hang under it; and how far its rim's underside is raised. In blocks. */
	static final double HEAP = 3.5, PUFF = 3.5, SAG = 1.8, RIM = 1.5;
	/** How far into cloud (see {@link CloudShell#inside}) it has heaped up most of the way. */
	private static final double HEAPED = 0.16;
	/** How big a puff is, in blocks, and how much of the cloud's outline is puffs too. */
	private static final double PUFFS = 13, RAGGED = 0.09;

	/**
	 * Columns of cloud, by number: from where to where each reaches, in blocks above the layer's bottom; and for their shade, 0 to 1
	 * each, how deep in cloud it is, how high its puff on top is and how far the one under it hangs, how whole it is (little at a
	 * cloud's rim), and how much of the shape up close it has.
	 */
	public static final class Columns {
		public float[] bottom = {}, top = {}, deep = {}, puff = {}, sag = {}, whole = {}, share = {};

		/** Makes room for so many. */
		public void room(int count) {
			if (top.length < count) {
				bottom = new float[count];
				top = new float[count];
				deep = new float[count];
				puff = new float[count];
				sag = new float[count];
				whole = new float[count];
				share = new float[count];
			}
		}

		/** Whether there is anything of one to draw. */
		public boolean isCloud(int column) {
			return top[column] - bottom[column] > 0.1f;
		}
	}

	private CloudPuffs() {
	}

	/** How much of the shape up close a cloud this far off has, 0 to 1. */
	public static double share(double distance) {
		double x = Math.clamp((REACH - distance) / (REACH - FULL), 0, 1);
		return x * x * (3 - 2 * x);
	}

	/**
	 * The shape of a column.
	 *
	 * @param x the place on the planet's ground under it, as the clouds drift (see {@link CloudShell#under}), in blocks from its center
	 * @param inside how far into cloud it is by itself
	 * @param cell how far into cloud the whole cell it is part of is
	 * @param share how much of the shape up close it has ({@link #share})
	 */
	static void shape(CloudShell clouds, double x, double y, double z, double inside, double cell, double share, Columns out, int column) {
		// Billows: round, with creases between them.
		double over = Math.min(1, 1.6 * Math.abs(clouds.puffs(x / PUFFS, y / PUFFS, z / PUFFS)));
		double under = Math.min(1, 1.6 * Math.abs(clouds.puffs(x / PUFFS + 57.3, y / PUFFS - 11.9, z / PUFFS + 5.7)));
		double in = cell + share * (inside + RAGGED * (over - 0.45) - cell), whole = Math.clamp(in / CloudShell.FADE, 0, 1);
		whole = whole * whole * (3 - 2 * whole);
		double deep = in <= CloudShell.FADE / 2 ? 0 : 1 - Math.exp((CloudShell.FADE / 2 - in) / HEAPED);
		out.top[column] = whole <= 0 ? 0 : (float) (whole * (CloudShell.THICK + share * PUFF * over) + share * deep * HEAP);
		out.bottom[column] = whole <= 0 ? 0 : (float) (share * ((1 - whole) * RIM - whole * SAG * under));
		out.deep[column] = (float) deep;
		out.puff[column] = (float) over;
		out.sag[column] = (float) under;
		out.whole[column] = (float) whole;
		out.share[column] = (float) share;
	}
}
