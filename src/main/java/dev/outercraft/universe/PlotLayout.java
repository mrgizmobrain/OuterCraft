package dev.outercraft.universe;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

/**
 * Where everything lives inside a "universe" dimension, for a world of one size ({@link Geometry}): pure arithmetic on
 * numbers, so nothing needs to be looked up or saved to find anything.
 *
 * <p>The world has four quarters round (0, 0):
 *
 * <pre>
 *                 +z
 *                  ^
 *     belt plots   |   planet faces
 *     (blocks)     |   (blocks)
 *   ---------------+---------------&gt; +x
 *     between the  |   planets' and
 *     stars        |   moons' spaces
 *     (no blocks)  |   (no blocks)
 * </pre>
 *
 * <p><b>Planet faces</b> (non-negative x and z): every face of every body has its own square plot, far enough from its
 * neighbors that a player standing in one can never have another inside render distance, by the body's
 * {@link BodySpec#number() number}:
 *
 * <pre>
 *   z
 *   ^   body 1:  [+Y][-Y][+X][-X][+Z][-Z]
 *   |   body 0:  [+Y][-Y][+X][-X][+Z][-Z]      each cell is plotSize blocks square,
 *   +----------------------------------&gt; x     with the planet's center in the middle
 * </pre>
 *
 * <p><b>Belt plots</b> (negative x, non-negative z): blocks that go round a body on an orbit of their own, such as the
 * asteroid belt's clusters, at normal block heights, in a grid by their {@link OrbitingPlot#number() number}.
 *
 * <p><b>Planets' and moons' spaces</b> (non-negative x, negative z), where things above a body's ceiling fall and
 * orbit, far above the highest block. A space's coordinates are the body's own plus its origin. The home system's are
 * the first rows, one square each, as they always were; every other system's bodies have a cube each, in a grid of
 * cubes that fills a layer and then the next one up (Phase 7c.3): empty space stacks.
 *
 * <p><b>Between the stars</b> (negative x and z) is {@link Interstellar}: the galaxy round home at full size, and a
 * star's space is its sphere there, home's included.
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
	public static final int WORLD_LIMIT = 29_900_000;

	/** The highest (and, negated, the lowest) anything is put: below the game's limit for entities, ±20 million. */
	public static final int TOP = 19_500_000;

	/** Room left round each body's cube, past its region of influence: more than any render distance. */
	private static final int CUBE_MARGIN = 1024;

	/** The place within a system of its star, in every system but home's (whose star is {@link SystemGenerator#STAR}). */
	public static final int OTHER_STAR = 0;

	/**
	 * The layout for one world size. At 1x it is what every world had before sizes could be chosen, so
	 * those worlds keep their maps where they were.
	 *
	 * @param plotSize side of one face plot, in blocks
	 * @param minY lowest block Y of the dimension
	 * @param maxY highest block Y of the dimension, exclusive
	 * @param spacePlotSize side of one of the home system's space plots, in blocks
	 * @param spaceOriginY world Y of a home body's center in its space plot, and of the lowest layer of cubes: high enough
	 *     that the whole plot is above the world
	 * @param spaceRadius how far a star's space reaches: its system's edge
	 * @param spaceColumns the home system's space plots per row before wrapping to the next row further into negative z
	 * @param scale the world's size it is for
	 * @param orbits the orbit size it is for
	 * @param cube side of one cube of another system's body's space: room for the biggest region of influence a body can
	 *     have, with a margin
	 * @param cubeColumns cubes along x
	 * @param cubeRows cubes along z, past the home system's rows
	 * @param cubeLayers layers of cubes, one above another
	 */
	public record Geometry(int plotSize, int minY, int maxY, int spacePlotSize, int spaceOriginY, int spaceRadius, int spaceColumns, double scale, double orbits,
			int cube, int cubeColumns, int cubeRows, int cubeLayers) {
		private record Key(double scale, double orbits) {
		}

		private static final Map<Key, Geometry> MADE = new ConcurrentHashMap<>();

		public static Geometry of(double scale) {
			return of(scale, WorldScale.ORBITS_DEFAULT);
		}

		/** {@link #of(double)} for a world whose bodies are this much nearer or farther apart ({@link WorldScale#ORBITS_DEFAULT}). */
		public static Geometry of(double scale, double orbits) {
			return MADE.computeIfAbsent(new Key(scale, orbits), k -> make(k.scale(), k.orbits()));
		}

		private static Geometry make(double scale, double orbits) {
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
			int spaceColumns = Math.min(64, WORLD_LIMIT / spacePlotSize);
			int homeDepth = Math.ceilDiv(BodySpec.PER_SYSTEM, spaceColumns) * spacePlotSize;
			int cube = (int) Math.ceil((2 * SystemGenerator.largestRegion(scale, orbits) + 2 * CUBE_MARGIN) / 4096) * 4096;
			int layers = (TOP - (spaceOriginY - cube / 2)) / cube;
			return new Geometry(plotSize, band.minY(), band.maxY(), spacePlotSize, spaceOriginY, spaceRadius, spaceColumns, scale, orbits, cube, WORLD_LIMIT / cube,
					(WORLD_LIMIT - homeDepth) / cube, layers);
		}

		/** How far into negative z the home system's space plots reach: as many rows as its body numbers need. Other systems' cubes start there. */
		public int homeSpaceDepth() {
			return Math.ceilDiv(BodySpec.PER_SYSTEM, spaceColumns) * spacePlotSize;
		}

		/** How many systems' bodies the cubes have room for, home's not counted. */
		public long cubeSystems() {
			return (long) cubeColumns * cubeRows * cubeLayers / (BodySpec.PER_SYSTEM - 1);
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

		/** Belt plots per row of their grid. */
		public int orbitingColumns() {
			return WORLD_LIMIT / plotSize;
		}

		/** Rows of belt plots there is room for. */
		public int orbitingRows() {
			return WORLD_LIMIT / plotSize;
		}

		// --- Planet faces ---

		/** Plot (world) X of the planet's center in the given face's map, by its {@link BodySpec#number() number}. */
		public int originX(int number, CubeFace face) {
			int column = number / ROWS;
			return (column * 6 + face.ordinal()) * plotSize + plotSize / 2;
		}

		/** Plot (world) Z of the planet's center in any of the body's face maps. */
		public int originZ(int number) {
			return (number % ROWS) * plotSize + plotSize / 2;
		}

		public FaceTransform faceTransform(int number, CubeFace face, int halfWidth) {
			checkHalfWidth(halfWidth);
			return new FaceTransform(face, originX(number, face), originY(halfWidth), originZ(number));
		}

		/**
		 * {@link BodySpec#number() Number} of the body whose face plot contains this block column, or -1 if the column is
		 * not in any face plot. The body may not exist; callers check that against the universe.
		 */
		public int bodyIndexAt(int blockX, int blockZ) {
			if (blockX < 0 || blockZ < 0) {
				return -1;
			}

			int cellX = blockX / plotSize, cellZ = blockZ / plotSize;
			return cellZ >= ROWS ? -1 : (cellX / 6) * ROWS + cellZ;
		}

		/** Which face's plot contains this block column. Only meaningful when {@link #bodyIndexAt} is not -1. */
		public CubeFace faceAt(int blockX) {
			return CubeFace.ALL[Math.floorMod(Math.floorDiv(blockX, plotSize), 6)];
		}

		// --- Planets' and moons' spaces ---

		/**
		 * Where the center of a system's body (by its place in the system) is in its space: x, y and z. Not for stars,
		 * whose spaces are their spheres between the stars ({@link Interstellar#place}).
		 */
		public int[] spaceOrigin(int system, int index) {
			if (system == 0) {
				return new int[] {(index % spaceColumns) * spacePlotSize + spacePlotSize / 2, spaceOriginY,
						-(index / spaceColumns) * spacePlotSize - spacePlotSize / 2};
			}

			long k = cubeOf(system, index), perLayer = (long) cubeColumns * cubeRows;
			int layer = (int) (k / perLayer), row = (int) (k % perLayer / cubeColumns), column = (int) (k % cubeColumns);
			return new int[] {column * cube + cube / 2, spaceOriginY + layer * cube, -homeSpaceDepth() - row * cube - cube / 2};
		}

		/** Which cube another system's body has: its system's block of them, in order of its place in the system. */
		private static long cubeOf(int system, int index) {
			return (long) (system - 1) * (BodySpec.PER_SYSTEM - 1) + (index - 1);
		}

		/**
		 * {@link BodySpec#number() Number} of the planet or moon whose space contains this block, or -1: in the home
		 * system's rows by column alone (as ever), past them in three dimensions. As with {@link #bodyIndexAt}, the body may
		 * not exist; and never a star (see {@link Interstellar}).
		 */
		public int spaceBodyIndexAt(int blockX, int blockY, int blockZ) {
			if (blockX < 0 || blockZ >= 0) {
				return -1;
			}

			if (-blockZ <= homeSpaceDepth()) {
				int column = blockX / spacePlotSize;
				int number = ((-blockZ - 1) / spacePlotSize) * spaceColumns + column;
				return column >= spaceColumns || number >= BodySpec.PER_SYSTEM || number == SystemGenerator.STAR ? -1 : number;
			}

			int column = blockX / cube, row = (-blockZ - 1 - homeSpaceDepth()) / cube, layer = Math.floorDiv(blockY - (spaceOriginY - cube / 2), cube);

			if (column >= cubeColumns || row >= cubeRows || layer < 0 || layer >= cubeLayers) {
				return -1;
			}

			long k = ((long) layer * cubeRows + row) * cubeColumns + column;
			long system = 1 + k / (BodySpec.PER_SYSTEM - 1);
			return system * BodySpec.PER_SYSTEM >= Integer.MAX_VALUE ? -1 : (int) (system * BodySpec.PER_SYSTEM + 1 + k % (BodySpec.PER_SYSTEM - 1));
		}

		// --- Belt plots ---

		/** World X of an orbiting plot's middle, by its {@link OrbitingPlot#number() number}. */
		public int orbitingOriginX(int number) {
			return -(number % orbitingColumns()) * plotSize - plotSize / 2;
		}

		/** World Z of an orbiting plot's middle, by its {@link OrbitingPlot#number() number}. */
		public int orbitingOriginZ(int number) {
			return (number / orbitingColumns()) * plotSize + plotSize / 2;
		}

		/**
		 * {@link OrbitingPlot#number() Number} of the orbiting plot containing this block column, or -1. As with
		 * {@link #bodyIndexAt}, it may not exist.
		 */
		public int orbitingIndexAt(int blockX, int blockZ) {
			if (blockX >= 0 || blockZ < 0) {
				return -1;
			}

			int column = (-blockX - 1) / plotSize, row = blockZ / plotSize;
			return column >= orbitingColumns() || row >= orbitingRows() ? -1 : row * orbitingColumns() + column;
		}
	}

	private PlotLayout() {
	}

	/** Plot (world) Y of the planet's center. The same on every face. */
	public static int originY(int halfWidth) {
		return SURFACE_Y - halfWidth;
	}

	public static void checkHalfWidth(int halfWidth) {
		if (halfWidth < 16 || halfWidth > MAX_HALF_WIDTH || halfWidth % 16 != 0) {
			throw new IllegalArgumentException(
					"Planet half-width must be a multiple of 16 between 16 and " + MAX_HALF_WIDTH + ", got " + halfWidth);
		}
	}
}
