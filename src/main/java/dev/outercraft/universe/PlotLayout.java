package dev.outercraft.universe;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

/**
 * Where each planet face's map lives inside the single "universe" dimension.
 *
 * <p>Every face of every body gets its own square <b>plot</b>, far enough from its neighbors that a
 * player standing in one can never have another inside normal render distance. The position of a
 * plot is pure arithmetic on the body's index, so nothing needs to be looked up or saved to find it.
 *
 * <pre>
 *   z
 *   ^   body 1:  [+Y][-Y][+X][-X][+Z][-Z]
 *   |   body 0:  [+Y][-Y][+X][-X][+Z][-Z]      each cell is plotSize blocks square,
 *   +----------------------------------> x     with the planet's center in the middle
 * </pre>
 *
 * <p>All face plots sit at non-negative x and z. Negative z holds the block-free <b>space plots</b>,
 * one per body: a much larger square where things above the body's "ceiling" fall and orbit. A space
 * plot's coordinates are simply the body's own coordinates plus the plot's origin, and that origin
 * sits far above the top of the world, so nothing in space is ever below the void or in shadow.
 *
 * <p>Negative x (with non-negative z) holds <b>orbiting plots</b> ({@link OrbitingPlot}): blocks that go
 * round a body on an orbit of their own, such as the asteroid belt's clusters, at normal block heights.
 *
 * <p>How big plots are, and how tall the world is, depends on the world's size ({@link Geometry}).
 * Everything here uses the geometry of the universe being played in.
 */
public final class PlotLayout {
	/**
	 * World Y of the nominal ground level on every face of every body: the first air block above a
	 * perfectly flat face. Matches vanilla's overworld so sea level, spawning and structures behave.
	 */
	public static final int SURFACE_Y = 64;

	/**
	 * Largest supported half-width. A face map runs from the body's center up to its ceiling, and a
	 * world can be at most 4064 blocks tall (-2032 to 2031), which a body this big just fits.
	 */
	public static final int MAX_HALF_WIDTH = 2240;

	/** Bodies per column of the layout before wrapping to the next six-plot-wide column. */
	private static final int ROWS = 2048;

	/** The largest coordinate anything may be placed at: the game's own limit, with a margin. */
	private static final int WORLD_LIMIT = 29_900_000;

	/**
	 * The layout for one world size. At 1x it is what every world had before sizes could be chosen, so
	 * those worlds keep their maps where they were.
	 *
	 * @param plotSize side of one face plot, in blocks
	 * @param minY lowest block Y of the dimension
	 * @param maxY highest block Y of the dimension, exclusive
	 * @param spacePlotSize side of one space plot, in blocks
	 * @param spaceOriginY world Y of a body's center in its space plot: high enough that the whole plot is above the world
	 * @param spaceRadius farthest from the body's center that its space plot may be used
	 * @param spaceColumns space plots per row before wrapping to the next row further into negative z
	 */
	public record Geometry(int plotSize, int minY, int maxY, int spacePlotSize, int spaceOriginY, int spaceRadius, int spaceColumns) {
		public static Geometry of(double scale) {
			return of(scale, WorldScale.ORBITS_DEFAULT);
		}

		/** {@link #of(double)} for a world whose bodies are this much nearer or farther apart ({@link WorldScale#ORBITS_DEFAULT}). */
		public static Geometry of(double scale, double orbits) {
			WorldScale.Band band = WorldScale.band(scale);
			// Room for the biggest body this world could have, plus a render distance (32 chunks) to the next plot's.
			double ceiling = BodySpec.ceilingRadius(WorldScale.halfWidth(WorldScale.LARGEST_BASE_HALF_WIDTH, band.upTo()));
			int plotSize = 4096;

			while (2 * ceiling + 1024 > plotSize) {
				plotSize *= 2;
			}

			// The star's space holds the whole system; a margin for anything flying out past the last planet.
			int spaceRadius = Math.max(120000, (int) Math.ceil(SystemGenerator.reach(scale, orbits) * 1.1 / 1000) * 1000);
			int spacePlotSize = 262144;

			while (2 * spaceRadius + 16384 > spacePlotSize) {
				spacePlotSize *= 2;
			}

			int spaceOriginY = Math.max(196608, Math.ceilDiv(spaceRadius + 65536, 4096) * 4096);
			return new Geometry(plotSize, band.minY(), band.maxY(), spacePlotSize, spaceOriginY, spaceRadius, Math.min(64, WORLD_LIMIT / spacePlotSize));
		}

		/** World Y of an orbiting plot's middle: halfway up the world, on a sub-chunk boundary. */
		public int orbitingCenterY() {
			return Math.floorDiv((minY + maxY) / 2, 16) * 16;
		}

		/** The farthest an orbiting plot can reach from its middle and still be inside the world's height. */
		public int maxOrbitingReach() {
			int room = Math.min(orbitingCenterY() - minY, maxY - 1 - orbitingCenterY()) - 16;
			return Math.floorDiv(room, 16) * 16;
		}
	}

	/** Orbiting plots per row before wrapping to the next row further into positive z. */
	private static final int ORBITING_COLUMNS = 64;

	private static volatile Geometry geometry = Geometry.of(1);

	private PlotLayout() {
	}

	/** The layout of the universe being played in (1x until one is set). */
	public static Geometry geometry() {
		return geometry;
	}

	/** Called with the universe being played in. */
	static void use(Geometry layout) {
		geometry = layout;
	}

	/** Side of one face plot in blocks. */
	public static int plotSize() {
		return geometry.plotSize();
	}

	/** Lowest block Y of the universe dimension. */
	public static int minY() {
		return geometry.minY();
	}

	/** Highest block Y of the universe dimension, exclusive. */
	public static int maxY() {
		return geometry.maxY();
	}

	/** World Y of a body's center in its space plot. */
	public static int spaceOriginY() {
		return geometry.spaceOriginY();
	}

	/** Farthest from a body's center that its space plot may be used. */
	public static int spaceRadius() {
		return geometry.spaceRadius();
	}

	/** Plot (world) X of the planet's center in the given face's map. */
	public static int originX(int bodyIndex, CubeFace face) {
		int column = bodyIndex / ROWS, size = plotSize();
		return (column * 6 + face.ordinal()) * size + size / 2;
	}

	/** Plot (world) Y of the planet's center. The same on every face. */
	public static int originY(int halfWidth) {
		return SURFACE_Y - halfWidth;
	}

	/** Plot (world) Z of the planet's center in any of the body's face maps. */
	public static int originZ(int bodyIndex) {
		int size = plotSize();
		return (bodyIndex % ROWS) * size + size / 2;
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

		int size = plotSize();
		int cellX = blockX / size;
		int cellZ = blockZ / size;

		if (cellZ >= ROWS) {
			return -1;
		}

		return (cellX / 6) * ROWS + cellZ;
	}

	/** Which face's plot contains this block column. Only meaningful when {@link #bodyIndexAt} is not -1. */
	public static CubeFace faceAt(int blockX) {
		return CubeFace.values()[Math.floorMod(Math.floorDiv(blockX, plotSize()), 6)];
	}

	/** World X of the body's center in its space plot. */
	public static int spaceOriginX(int bodyIndex) {
		Geometry g = geometry;
		return (bodyIndex % g.spaceColumns()) * g.spacePlotSize() + g.spacePlotSize() / 2;
	}

	/** World Z of the body's center in its space plot. */
	public static int spaceOriginZ(int bodyIndex) {
		Geometry g = geometry;
		return -(bodyIndex / g.spaceColumns()) * g.spacePlotSize() - g.spacePlotSize() / 2;
	}

	/**
	 * Index of the body whose space plot contains this block column, or -1 if the column is not in
	 * any space plot. As with {@link #bodyIndexAt}, the body may not exist.
	 */
	public static int spaceBodyIndexAt(int blockX, int blockZ) {
		if (blockX < 0 || blockZ >= 0) {
			return -1;
		}

		Geometry g = geometry;
		int column = blockX / g.spacePlotSize();
		return column >= g.spaceColumns() ? -1 : ((-blockZ - 1) / g.spacePlotSize()) * g.spaceColumns() + column;
	}

	/** World X of an orbiting plot's middle. Orbiting plots sit at negative x and non-negative z, which nothing else uses. */
	public static int orbitingOriginX(int index) {
		int size = plotSize();
		return -(index % ORBITING_COLUMNS) * size - size / 2;
	}

	/** World Y of every orbiting plot's middle. */
	public static int orbitingOriginY() {
		return geometry.orbitingCenterY();
	}

	/** World Z of an orbiting plot's middle. */
	public static int orbitingOriginZ(int index) {
		int size = plotSize();
		return (index / ORBITING_COLUMNS) * size + size / 2;
	}

	/** Index of the orbiting plot containing this block column, or -1. As with {@link #bodyIndexAt}, it may not exist. */
	public static int orbitingIndexAt(int blockX, int blockZ) {
		if (blockX >= 0 || blockZ < 0) {
			return -1;
		}

		int size = plotSize();
		int column = (-blockX - 1) / size, row = blockZ / size;
		return column >= ORBITING_COLUMNS || row >= ROWS ? -1 : row * ORBITING_COLUMNS + column;
	}

	public static void checkHalfWidth(int halfWidth) {
		if (halfWidth < 16 || halfWidth > MAX_HALF_WIDTH || halfWidth % 16 != 0) {
			throw new IllegalArgumentException(
					"Planet half-width must be a multiple of 16 between 16 and " + MAX_HALF_WIDTH + ", got " + halfWidth);
		}
	}
}
