package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import dev.outercraft.WorldMemory;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

/**
 * Where everything lives inside a "universe" dimension, for a world of one size ({@link Geometry}): pure arithmetic on
 * numbers, so nothing needs to be looked up or saved to find anything.
 *
 * <p>The whole galaxy is the whole world (Phase 7c.4, asked for on 2026-12-15: "if we could have the entire galaxy be an
 * entire minecraft world ... the block areas be in the corners since the galaxy is a circle ... the black hole can be at
 * the center of the world"):
 *
 * <pre>
 *        +-----------------------------+
 *        |corner  .-~~~~~~~~~~~~-.     |
 *        |     .'                 '.   |     the circle: between the stars ({@link Interstellar}),
 *        |   /     the galaxy,       \ |     the galaxy's disk flat in it, its middle at y 0 and
 *        |  |      black hole at     | |     its black hole at (0, 0, 0); above it, the planets'
 *        |  |      (0, 0, 0)         | |     and moons' spaces
 *        |   \                       / |
 *        |     '.                 .'   |     the corners: every system's blocks, a tile each
 *        |corner  '-~~~~~~~~~~~~-'     |
 *        +-----------------------------+
 * </pre>
 *
 * <p><b>Blocks</b> are in the four corners the round galaxy leaves: each system has a tile of 16 by 16 plots there
 * ({@link #TILE_PLOTS}), by its number. Each row of a tile holds two bodies' six faces, then four belt plots:
 *
 * <pre>
 *   z
 *   ^   row 1:  [+Y][-Y][+X][-X][+Z][-Z] [+Y][-Y][+X][-X][+Z][-Z] [b4][b5][b6][b7]   bodies 2 and 3, belt plots 4 to 7
 *   |   row 0:  [+Y][-Y][+X][-X][+Z][-Z] [+Y][-Y][+X][-X][+Z][-Z] [b0][b1][b2][b3]   bodies 0 and 1, belt plots 0 to 3
 *   +------------------------------------------------------------------------------&gt; x
 * </pre>
 *
 * Each cell is a plot, far enough from its neighbors that a player standing in one can never have another inside render
 * distance; a face's plot has its body's center in the middle, a belt plot its cluster.
 *
 * <p><b>Between the stars</b> is the circle round the world's middle out to {@link Interstellar#REACH}, from
 * {@link Interstellar#TOP} below y 0 to as far above: no blocks, not even at the blocks' heights. A star's space is its
 * sphere there.
 *
 * <p><b>Planets' and moons' spaces</b>, where things above a body's ceiling fall and orbit, are above the galaxy, over
 * the circle (so that no plot with blocks shares their columns): each body a cube ({@link Geometry#cube}), a system's
 * one after another, filling a layer and then the next one up; home's, whose planet's region is bigger than any other
 * system's bodies' can be (it holds its moon wherever the orbit size puts it), in a row of bigger cubes of their own
 * ({@link Geometry#homeCube}) along the first edge.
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

	/** The largest coordinate anything may be placed at: the game's own limit, with a margin. */
	public static final int WORLD_LIMIT = 29_900_000;

	/** A system's tile of plots is this many plots square. */
	public static final int TILE_PLOTS = 16;
	/** Of a tile's columns of plots, how many hold faces: two bodies' six each. The rest hold belt plots. */
	private static final int FACE_COLUMNS = 12;
	/** Belt plots in a row of a tile. */
	private static final int BELTS_PER_ROW = TILE_PLOTS - FACE_COLUMNS;
	/** How far the corners' tiles keep outside the circle between the stars. */
	public static final int CORNER_MARGIN = 4096;

	/**
	 * The heights of the planets' and moons' spaces: above the galaxy ({@link Interstellar#TOP}), below the height past
	 * which the game's keys for where entities are saved wrap round (±8,388,608).
	 */
	public static final int SPACE_FLOOR = 6_400_000, SPACE_CEILING = 8_380_000;

	/** Room left round each body's cube, past its region of influence: more than any render distance. */
	private static final int CUBE_MARGIN = 1024;
	/**
	 * How far (blocks) home's bodies' regions reach at most, at 1x and the usual orbits, as a share of which they grow
	 * with the world's size and orbit size: Cradle's, about 6,000 (some 6,900 at the smallest size, whose skies keep their
	 * height), with room to spare.
	 */
	private static final double HOME_REGION = 9000;

	/** The place within a system of its star, in every system but home's (whose star is {@link SystemGenerator#STAR}). */
	public static final int OTHER_STAR = 0;

	/** Spaces a system has: every body but its star. */
	private static final int SPACES_PER_SYSTEM = BodySpec.PER_SYSTEM - 1;

	/** The layout for one world size and orbit size: found with {@link #of}, one of each. */
	public static final class Geometry {
		private record Key(double scale, double orbits) {
		}

		private static final Map<Key, Geometry> MADE = WorldMemory.ofWorld(new ConcurrentHashMap<>());
		private static volatile @Nullable Geometry lastMade;

		private final int plotSize, minY, maxY, spaceOriginY, spaceRadius, cube, cubeColumns, cubeRows, cubeLayers, cubeLow, homeCube;
		private final double scale, orbits, blocksPerParsec;
		/** Side of a system's tile, blocks. */
		private final int tile;
		/** Tiles from the middle to the world's edge, along x or z: tiles are numbered -tilesOut up to tilesOut - 1. */
		private final int tilesOut;
		/**
		 * The corner tiles in the +x, +z corner, in the order systems are given them, by their place counted from the middle
		 * ({@code 0} is the tile from x and z 0 up to one tile): the other corners mirror it.
		 */
		private final int[] rankX, rankZ;
		/** Each tile of the +x, +z quarter's place in that order ({@code tz * tilesOut + tx}), or -1 if it is not a corner's. */
		private final int[] rankOf;

		private Geometry(double scale, double orbits) {
			this.scale = scale;
			this.orbits = orbits;
			WorldScale.Band band = WorldScale.band(scale);
			minY = band.minY();
			maxY = band.maxY();
			// Room for the biggest body this world could have, plus a render distance (32 chunks) to the next plot's.
			double ceiling = BodySpec.ceilingRadius(WorldScale.halfWidth(WorldScale.LARGEST_BASE_HALF_WIDTH, band.upTo()));
			int plot = 4096;

			while (2 * ceiling + 1024 > plot) {
				plot *= 2;
			}

			plotSize = plot;
			// The star's space holds the whole system; a margin for anything flying out past the last planet.
			spaceRadius = Math.max(120000, (int) Math.ceil(SystemGenerator.reach(scale, orbits) * 1.1 / 1000) * 1000);
			// The galaxy's disk as wide as the circle, its edge's spheres just inside it.
			blocksPerParsec = (Interstellar.REACH - spaceRadius - CORNER_MARGIN) / Galaxy.RADIUS;

			// Planets' and moons' spaces: cubes in a square within the circle, layers going up.
			cube = (int) Math.ceil((2 * SystemGenerator.largestRegion(scale, orbits) + 2 * CUBE_MARGIN) / 4096) * 4096;
			cubeColumns = (int) ((2 * (Interstellar.REACH / Math.sqrt(2) - CORNER_MARGIN)) / cube);
			cubeLow = -cubeColumns * cube / 2;
			homeCube = Math.max(cube, (int) Math.ceil((2 * HOME_REGION * scale * orbits + 2 * CUBE_MARGIN) / 4096) * 4096);
			cubeRows = (-2 * cubeLow - homeCube) / cube;
			cubeLayers = (SPACE_CEILING - SPACE_FLOOR) / cube;
			spaceOriginY = SPACE_FLOOR + homeCube / 2;

			// The corners' tiles: wholly outside the circle, inside the world.
			tile = TILE_PLOTS * plotSize;
			tilesOut = WORLD_LIMIT / tile;
			List<int[]> corner = new ArrayList<>();
			double clear = Interstellar.REACH + CORNER_MARGIN;

			for (int tz = 0; tz < tilesOut; tz++) {
				for (int tx = 0; tx < tilesOut; tx++) {
					// Its nearest point to the middle.
					double x = (double) tx * tile, z = (double) tz * tile;

					if (x * x + z * z >= clear * clear) {
						corner.add(new int[] {tx, tz});
					}
				}
			}

			// Nearest the middle first, ring by ring a tile wide, and in each ring nearest halfway between the axes first:
			// home's at the circle's edge, halfway between them.
			corner.sort(Comparator.<int[]>comparingInt(t -> (int) ((Math.sqrt((double) t[0] * t[0] + (double) t[1] * t[1]) * tile - clear) / tile))
					.thenComparingInt(t -> Math.abs(t[0] - t[1])).thenComparingInt(t -> t[0]).thenComparingInt(t -> t[1]));
			rankX = new int[corner.size()];
			rankZ = new int[corner.size()];
			rankOf = new int[tilesOut * tilesOut];
			Arrays.fill(rankOf, -1);

			for (int i = 0; i < corner.size(); i++) {
				rankX[i] = corner.get(i)[0];
				rankZ[i] = corner.get(i)[1];
				rankOf[rankZ[i] * tilesOut + rankX[i]] = i;
			}
		}

		public static Geometry of(double scale) {
			return of(scale, WorldScale.ORBITS_DEFAULT);
		}

		/** {@link #of(double)} for a world whose bodies are this much nearer or farther apart ({@link WorldScale#ORBITS_DEFAULT}). */
		public static Geometry of(double scale, double orbits) {
			// The last one asked for first: it is asked for many times a frame, nearly always the same.
			Geometry last = lastMade;

			if (last != null && last.scale == scale && last.orbits == orbits) {
				return last;
			}

			Geometry made = MADE.computeIfAbsent(new Key(scale, orbits), k -> new Geometry(k.scale(), k.orbits()));
			lastMade = made;
			return made;
		}

		/** Side of one face plot (and belt plot), in blocks. */
		public int plotSize() {
			return plotSize;
		}

		/** Lowest block Y of the dimension. */
		public int minY() {
			return minY;
		}

		/** Highest block Y of the dimension, exclusive. */
		public int maxY() {
			return maxY;
		}

		/** World Y of the middle of home's bodies' spaces. */
		public int spaceOriginY() {
			return spaceOriginY;
		}

		/** How far a star's space reaches: its system's edge. */
		public int spaceRadius() {
			return spaceRadius;
		}

		/** The world's size it is for. */
		public double scale() {
			return scale;
		}

		/** The orbit size it is for. */
		public double orbits() {
			return orbits;
		}

		/** Side of one cube of a body's space: room for the biggest region of influence a body can have, with a margin. */
		public int cube() {
			return cube;
		}

		/** Side of one of home's bodies' cubes: room for its planet's region, which is bigger than any other system's bodies' can be. */
		public int homeCube() {
			return homeCube;
		}

		/** Cubes along x. */
		public int cubeColumns() {
			return cubeColumns;
		}

		/** Cubes along z, past home's row. */
		public int cubeRows() {
			return cubeRows;
		}

		/** Layers of cubes, one above another. */
		public int cubeLayers() {
			return cubeLayers;
		}

		/** Blocks to a parsec between the stars: the galaxy's disk as wide as the circle ({@link Interstellar#REACH}). */
		public double blocksPerParsec() {
			return blocksPerParsec;
		}

		/** Side of a system's tile of plots in the corners, blocks. */
		public int tile() {
			return tile;
		}

		/** How many systems the corners have tiles for. */
		public int cornerSystems() {
			return 4 * rankX.length;
		}

		/** How many systems' bodies the cubes have room for, home's counted. */
		public long cubeSystems() {
			return 1 + (long) cubeColumns * cubeRows * cubeLayers / SPACES_PER_SYSTEM;
		}

		/** How many systems there is room for: a tile in the corners and cubes for their bodies' spaces each. */
		public int systemRoom() {
			return (int) Math.min(cornerSystems(), cubeSystems());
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

		// --- Tiles ---

		/** The x, then z, of the tile of a system (in tiles from the middle; a tile's lowest corner is that times {@link #tile}). */
		private int tileX(int system) {
			int corner = system & 3, x = rankX[system >> 2];
			return corner == 0 || corner == 3 ? x : -1 - x;
		}

		private int tileZ(int system) {
			int corner = system & 3, z = rankZ[system >> 2];
			return corner == 0 || corner == 1 ? z : -1 - z;
		}

		/** The system whose tile holds this block column, or -1. The system may not exist; callers check that against the universe. */
		public int systemAt(int blockX, int blockZ) {
			int tx = Math.floorDiv(blockX, tile), tz = Math.floorDiv(blockZ, tile);
			int corner = tx >= 0 ? tz >= 0 ? 0 : 3 : tz >= 0 ? 1 : 2;
			int mx = tx >= 0 ? tx : -1 - tx, mz = tz >= 0 ? tz : -1 - tz;

			if (mx >= tilesOut || mz >= tilesOut) {
				return -1;
			}

			int rank = rankOf[mz * tilesOut + mx];
			return rank < 0 ? -1 : rank * 4 + corner;
		}

		/** The column (0 to 15) of plots within its tile that a block column is in. */
		private int columnInTile(int blockX) {
			return Math.floorMod(Math.floorDiv(blockX, plotSize), TILE_PLOTS);
		}

		private int rowInTile(int blockZ) {
			return Math.floorMod(Math.floorDiv(blockZ, plotSize), TILE_PLOTS);
		}

		/** Whether a system has a tile in the corners. */
		private boolean hasTile(int system) {
			return system >= 0 && (system >> 2) < rankX.length;
		}

		// --- Planet faces ---

		/** Plot (world) X of the planet's center in the given face's map, by its {@link BodySpec#number() number}. */
		public int originX(int number, CubeFace face) {
			int system = BodySpec.systemOf(number), index = BodySpec.indexOf(number);
			checkTile(system);
			return tileX(system) * tile + ((index & 1) * 6 + face.ordinal()) * plotSize + plotSize / 2;
		}

		/** Plot (world) Z of the planet's center in any of the body's face maps. */
		public int originZ(int number) {
			int system = BodySpec.systemOf(number), index = BodySpec.indexOf(number);
			checkTile(system);
			return tileZ(system) * tile + (index >> 1) * plotSize + plotSize / 2;
		}

		private void checkTile(int system) {
			if (!hasTile(system)) {
				throw new IllegalArgumentException("No tile for system " + system + ": the corners hold " + cornerSystems());
			}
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
			int column = columnInTile(blockX);

			if (column >= FACE_COLUMNS) {
				return -1;
			}

			int system = systemAt(blockX, blockZ);
			return system < 0 || system >= Integer.MAX_VALUE / BodySpec.PER_SYSTEM ? -1 : system * BodySpec.PER_SYSTEM + rowInTile(blockZ) * 2 + column / 6;
		}

		/** Which face's plot contains this block column. Only meaningful when {@link #bodyIndexAt} is not -1. */
		public CubeFace faceAt(int blockX) {
			return CubeFace.ALL[columnInTile(blockX) % 6];
		}

		// --- Planets' and moons' spaces ---

		/** Which of its system's spaces a body has (its place in the system, its star's skipped). */
		private static int slotOf(int system, int index) {
			int star = system == 0 ? SystemGenerator.STAR : OTHER_STAR;
			return index < star ? index : index - 1;
		}

		/** The body with a system's space: the other way from {@link #slotOf}. */
		private static int indexOfSlot(int system, int slot) {
			int star = system == 0 ? SystemGenerator.STAR : OTHER_STAR;
			return slot < star ? slot : slot + 1;
		}

		/**
		 * Where the center of a system's body (by its place in the system) is in its space: x, y and z. Not for stars,
		 * whose spaces are their spheres between the stars ({@link Interstellar#place}).
		 */
		public int[] spaceOrigin(int system, int index) {
			if (system == 0) {
				return new int[] {cubeLow + slotOf(0, index) * homeCube + homeCube / 2, spaceOriginY, cubeLow + homeCube / 2};
			}

			long k = (long) (system - 1) * SPACES_PER_SYSTEM + slotOf(system, index), perLayer = (long) cubeColumns * cubeRows;
			int layer = (int) (k / perLayer), row = (int) (k % perLayer / cubeColumns), column = (int) (k % cubeColumns);
			return new int[] {cubeLow + column * cube + cube / 2, SPACE_FLOOR + layer * cube + cube / 2, cubeLow + homeCube + row * cube + cube / 2};
		}

		/**
		 * {@link BodySpec#number() Number} of the planet or moon whose space contains this block, or -1. As with
		 * {@link #bodyIndexAt}, the body may not exist; and never a star (see {@link Interstellar}).
		 */
		public int spaceBodyIndexAt(int blockX, int blockY, int blockZ) {
			if (blockY < SPACE_FLOOR) {
				return -1;
			}

			if (blockZ >= cubeLow && blockZ < cubeLow + homeCube) {
				int slot = Math.floorDiv(blockX - cubeLow, homeCube);
				return blockX < cubeLow || slot >= SPACES_PER_SYSTEM || blockY >= SPACE_FLOOR + homeCube ? -1 : indexOfSlot(0, slot);
			}

			int column = Math.floorDiv(blockX - cubeLow, cube), row = Math.floorDiv(blockZ - cubeLow - homeCube, cube), layer = Math.floorDiv(blockY - SPACE_FLOOR, cube);

			if (column < 0 || row < 0 || column >= cubeColumns || row >= cubeRows || layer >= cubeLayers) {
				return -1;
			}

			long k = ((long) layer * cubeRows + row) * cubeColumns + column;
			long system = 1 + k / SPACES_PER_SYSTEM;
			return system >= Integer.MAX_VALUE / BodySpec.PER_SYSTEM ? -1 : (int) (system * BodySpec.PER_SYSTEM + indexOfSlot((int) system, (int) (k % SPACES_PER_SYSTEM)));
		}

		// --- Belt plots ---

		/** World X of an orbiting plot's middle, by its {@link OrbitingPlot#number() number}. */
		public int orbitingOriginX(int number) {
			int system = Math.floorDiv(number, OrbitingPlot.PER_SYSTEM), index = Math.floorMod(number, OrbitingPlot.PER_SYSTEM);
			checkTile(system);
			return tileX(system) * tile + (FACE_COLUMNS + index % BELTS_PER_ROW) * plotSize + plotSize / 2;
		}

		/** World Z of an orbiting plot's middle, by its {@link OrbitingPlot#number() number}. */
		public int orbitingOriginZ(int number) {
			int system = Math.floorDiv(number, OrbitingPlot.PER_SYSTEM), index = Math.floorMod(number, OrbitingPlot.PER_SYSTEM);
			checkTile(system);
			return tileZ(system) * tile + (index / BELTS_PER_ROW) * plotSize + plotSize / 2;
		}

		/**
		 * {@link OrbitingPlot#number() Number} of the orbiting plot containing this block column, or -1. As with
		 * {@link #bodyIndexAt}, it may not exist.
		 */
		public int orbitingIndexAt(int blockX, int blockZ) {
			int column = columnInTile(blockX);

			if (column < FACE_COLUMNS) {
				return -1;
			}

			int system = systemAt(blockX, blockZ);
			return system < 0 || system >= Integer.MAX_VALUE / OrbitingPlot.PER_SYSTEM ? -1
					: system * OrbitingPlot.PER_SYSTEM + rowInTile(blockZ) * BELTS_PER_ROW + column - FACE_COLUMNS;
		}

		@Override
		public String toString() {
			return "Geometry[" + scale + "x, orbits " + orbits + "]";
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
