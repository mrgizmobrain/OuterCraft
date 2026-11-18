package dev.outercraft.universe;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

/**
 * Where each planet face's map lives inside the single "universe" dimension.
 *
 * <p>Every face of every body gets its own square <b>plot</b>, far enough from its neighbours that a
 * player standing in one can never have another inside normal render distance. The position of a
 * plot is pure arithmetic on the body's index, so nothing needs to be looked up or saved to find it.
 *
 * <pre>
 *   z
 *   ^   body 1:  [+Y][-Y][+X][-X][+Z][-Z]
 *   |   body 0:  [+Y][-Y][+X][-X][+Z][-Z]      each cell is PLOT_SIZE blocks square,
 *   +----------------------------------> x     with the planet's centre in the middle
 * </pre>
 *
 * <p>All face plots sit at non-negative x and z. Negative z holds the block-free <b>space plots</b>,
 * one per body: a much larger square where things above the body's "ceiling" fall and orbit. A space
 * plot's coordinates are simply the body's own coordinates plus the plot's origin, and that origin
 * sits far above the top of the world, so nothing in space is ever below the void or in shadow.
 */
public final class PlotLayout {
	/** Side of one plot in blocks (256 chunks). */
	public static final int PLOT_SIZE = 4096;

	/**
	 * World Y of the nominal ground level on every face of every body: the first air block above a
	 * perfectly flat face. Matches vanilla's overworld so sea level, spawning and structures behave.
	 */
	public static final int SURFACE_Y = 64;

	/** Largest supported half-width, limited by the dimension's depth below {@link #SURFACE_Y}. */
	public static final int MAX_HALF_WIDTH = 512;

	/** Lowest and highest (exclusive) block Y of the universe dimension. Must match its dimension type. */
	public static final int MIN_Y = SURFACE_Y - MAX_HALF_WIDTH;
	public static final int MAX_Y = 384;

	/** Bodies per column of the layout before wrapping to the next six-plot-wide column. */
	private static final int ROWS = 2048;

	private PlotLayout() {
	}

	/** Plot (world) X of the planet's centre in the given face's map. */
	public static int originX(int bodyIndex, CubeFace face) {
		int column = bodyIndex / ROWS;
		return (column * 6 + face.ordinal()) * PLOT_SIZE + PLOT_SIZE / 2;
	}

	/** Plot (world) Y of the planet's centre. The same on every face. */
	public static int originY(int halfWidth) {
		return SURFACE_Y - halfWidth;
	}

	/** Plot (world) Z of the planet's centre in any of the body's face maps. */
	public static int originZ(int bodyIndex) {
		return (bodyIndex % ROWS) * PLOT_SIZE + PLOT_SIZE / 2;
	}

	public static FaceTransform faceTransform(int bodyIndex, CubeFace face, int halfWidth) {
		checkHalfWidth(halfWidth);
		return new FaceTransform(face, originX(bodyIndex, face), originY(halfWidth), originZ(bodyIndex));
	}

	/**
	 * Index of the body whose face plot contains this block column, or -1 if the column is not in
	 * any face plot. The body may not exist; callers check that against the universe.
	 */
	public static int bodyIndexAt(int blockX, int blockZ) {
		if (blockX < 0 || blockZ < 0) {
			return -1;
		}

		int cellX = blockX / PLOT_SIZE;
		int cellZ = blockZ / PLOT_SIZE;

		if (cellZ >= ROWS) {
			return -1;
		}

		return (cellX / 6) * ROWS + cellZ;
	}

	/** Which face's plot contains this block column. Only meaningful when {@link #bodyIndexAt} is not -1. */
	public static CubeFace faceAt(int blockX) {
		return CubeFace.values()[Math.floorMod(Math.floorDiv(blockX, PLOT_SIZE), 6)];
	}

	/** Side of one space plot in blocks. */
	public static final int SPACE_PLOT_SIZE = 262144;

	/** World Y of the body's centre in its space plot: high enough that the whole plot is above the world. */
	public static final int SPACE_ORIGIN_Y = 196608;

	/** Farthest from the body's centre that its space plot may be used. */
	public static final int SPACE_RADIUS = 120000;

	/** Space plots per row before wrapping to the next row further into negative z. */
	private static final int SPACE_COLUMNS = 64;

	/** World X of the body's centre in its space plot. */
	public static int spaceOriginX(int bodyIndex) {
		return (bodyIndex % SPACE_COLUMNS) * SPACE_PLOT_SIZE + SPACE_PLOT_SIZE / 2;
	}

	/** World Z of the body's centre in its space plot. */
	public static int spaceOriginZ(int bodyIndex) {
		return -(bodyIndex / SPACE_COLUMNS) * SPACE_PLOT_SIZE - SPACE_PLOT_SIZE / 2;
	}

	/**
	 * Index of the body whose space plot contains this block column, or -1 if the column is not in
	 * any space plot. As with {@link #bodyIndexAt}, the body may not exist.
	 */
	public static int spaceBodyIndexAt(int blockX, int blockZ) {
		if (blockX < 0 || blockZ >= 0) {
			return -1;
		}

		int column = blockX / SPACE_PLOT_SIZE;
		return column >= SPACE_COLUMNS ? -1 : ((-blockZ - 1) / SPACE_PLOT_SIZE) * SPACE_COLUMNS + column;
	}

	public static void checkHalfWidth(int halfWidth) {
		if (halfWidth < 16 || halfWidth > MAX_HALF_WIDTH || halfWidth % 16 != 0) {
			throw new IllegalArgumentException(
					"Planet half-width must be a multiple of 16 between 16 and " + MAX_HALF_WIDTH + ", got " + halfWidth);
		}
	}
}
