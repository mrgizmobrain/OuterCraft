package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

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
 * <p>Bodies are placed by their {@link BodySpec#number() number}, which counts every star system's bodies, home's
 * first, so home's are where they always were.
 *
 * <p>All face plots sit at non-negative x and z. Negative z holds the block-free <b>space plots</b>,
 * one per body: a much larger square where things above the body's "ceiling" fall and orbit. A space
 * plot's coordinates are simply the body's own coordinates plus the plot's origin, and that origin
 * sits far above the top of the world, so nothing in space is ever below the void or in shadow.
 *
 * <p>The home system's space plots are the first row. Every other system has one square <b>cell</b> of space in
 * the rows after it ({@link Cells}): its star's space in the middle, and its planets' and moons' spaces in the
 * cell's corners, which the star's space, ending at {@link Geometry#spaceRadius}, never reaches.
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
	 * @param scale the world's size it is for
	 * @param orbits the orbit size it is for
	 */
	public record Geometry(int plotSize, int minY, int maxY, int spacePlotSize, int spaceOriginY, int spaceRadius, int spaceColumns, double scale, double orbits) {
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
			return new Geometry(plotSize, band.minY(), band.maxY(), spacePlotSize, spaceOriginY, spaceRadius, Math.min(64, WORLD_LIMIT / spacePlotSize), scale,
					orbits);
		}

		/** How far into negative z the home system's space plots reach: as many rows as its body numbers need. Other systems' cells start there. */
		public int homeSpaceDepth() {
			return Math.ceilDiv(BodySpec.PER_SYSTEM, spaceColumns) * spacePlotSize;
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

	/**
	 * Orbiting plots per row: the home system's are the first row; every other system's are a row of their own,
	 * past home's columns.
	 */
	private static final int ORBITING_COLUMNS = OrbitingPlot.PER_SYSTEM;

	/** Room left round each corner plot of a system's cell, past what its body uses: more than any render distance. */
	private static final int SLOT_MARGIN = 1024;

	/**
	 * How the other star systems' cells are laid out for one geometry.
	 *
	 * @param size side of a cell, in blocks: room for the star's space and its corners' plots, a whole number of corner plots
	 * @param slot side of one corner plot, room for the biggest region of influence a planet can have
	 * @param columns cells per row
	 * @param rows rows of cells, after the home system's row
	 * @param slots where each corner plot's middle is, from the cell's middle: x, z, x, z, ...
	 */
	public record Cells(int size, int slot, int columns, int rows, int[] slots) {
		/** How many systems fit, home's included. */
		public int capacity() {
			return 1 + columns * rows;
		}

		/** For a geometry. */
		public static Cells of(Geometry g) {
			double region = SystemGenerator.largestRegion(g.scale(), g.orbits());
			int slot = 4096;

			while (slot < 2 * region + 2 * SLOT_MARGIN) {
				slot *= 2;
			}

			// The star's space, then as much more as its corners need for every planet and moon.
			int size = Math.ceilDiv(2 * (g.spaceRadius() + SLOT_MARGIN), slot) * slot;

			while (true) {
				int[] slots = corners(size, slot, g.spaceRadius() + SLOT_MARGIN);

				if (slots.length / 2 >= BodySpec.PER_SYSTEM - 1) {
					return new Cells(size, slot, WORLD_LIMIT / size, (WORLD_LIMIT - g.homeSpaceDepth()) / size, java.util.Arrays.copyOf(slots, 2 * (BodySpec.PER_SYSTEM - 1)));
				}

				size += slot;
			}
		}

		/** The corner plots of a cell, nearest the middle first: every square of the grid wholly farther than {@code clear} from it. */
		private static int[] corners(int size, int slot, double clear) {
			List<int[]> found = new ArrayList<>();
			int half = size / 2, across = size / slot;

			for (int i = 0; i < across; i++) {
				for (int j = 0; j < across; j++) {
					int x0 = -half + i * slot, z0 = -half + j * slot;
					// The square's nearest point to the middle.
					double nx = Math.max(0, Math.max(x0, -(x0 + slot))), nz = Math.max(0, Math.max(z0, -(z0 + slot)));

					if (Math.hypot(nx, nz) >= clear) {
						found.add(new int[] {x0 + slot / 2, z0 + slot / 2});
					}
				}
			}

			found.sort(Comparator.<int[]>comparingDouble(c -> Math.hypot(c[0], c[1])).thenComparingDouble(c -> Math.atan2(c[1], c[0])));
			int[] out = new int[2 * found.size()];

			for (int k = 0; k < found.size(); k++) {
				out[2 * k] = found.get(k)[0];
				out[2 * k + 1] = found.get(k)[1];
			}

			return out;
		}
	}

	private static final Map<Geometry, Cells> CELLS = new ConcurrentHashMap<>();

	/** How the other star systems' cells are laid out in the universe being played in. */
	public static Cells cells() {
		return cells(geometry);
	}

	/** How the other star systems' cells are laid out for a geometry. */
	public static Cells cells(Geometry g) {
		return CELLS.computeIfAbsent(g, Cells::of);
	}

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
		return CubeFace.ALL[Math.floorMod(Math.floorDiv(blockX, plotSize()), 6)];
	}

	/** The place within a system of its star, in every system but home's (whose star is {@link SystemGenerator#STAR}). */
	public static final int OTHER_STAR = 0;

	/** World X of a body's center in its space plot, by its {@link BodySpec#number() number}. */
	public static int spaceOriginX(int number) {
		return spaceOriginX(BodySpec.systemOf(number), BodySpec.indexOf(number));
	}

	/** World Z of a body's center in its space plot, by its {@link BodySpec#number() number}. */
	public static int spaceOriginZ(int number) {
		return spaceOriginZ(BodySpec.systemOf(number), BodySpec.indexOf(number));
	}

	/** World X of the center of a system's body (by its place in the system) in its space plot. */
	public static int spaceOriginX(int system, int index) {
		Geometry g = geometry;

		if (system == 0) {
			return (index % g.spaceColumns()) * g.spacePlotSize() + g.spacePlotSize() / 2;
		}

		Cells cells = cells(g);
		int cell = system - 1, middle = (cell % cells.columns()) * cells.size() + cells.size() / 2;
		return index == OTHER_STAR ? middle : middle + cells.slots()[2 * (index - 1)];
	}

	/** World Z of the center of a system's body (by its place in the system) in its space plot. */
	public static int spaceOriginZ(int system, int index) {
		Geometry g = geometry;

		if (system == 0) {
			return -(index / g.spaceColumns()) * g.spacePlotSize() - g.spacePlotSize() / 2;
		}

		Cells cells = cells(g);
		int cell = system - 1, middle = -g.homeSpaceDepth() - (cell / cells.columns()) * cells.size() - cells.size() / 2;
		return index == OTHER_STAR ? middle : middle + cells.slots()[2 * (index - 1) + 1];
	}

	/**
	 * {@link BodySpec#number() Number} of the body whose space plot contains this block column, or -1 if the column
	 * is not in any space plot. As with {@link #bodyIndexAt}, the body may not exist.
	 */
	public static int spaceBodyIndexAt(int blockX, int blockZ) {
		if (blockX < 0 || blockZ >= 0) {
			return -1;
		}

		Geometry g = geometry;

		if (-blockZ <= g.homeSpaceDepth()) {
			// The home system's rows.
			int column = blockX / g.spacePlotSize();
			int number = ((-blockZ - 1) / g.spacePlotSize()) * g.spaceColumns() + column;
			return column >= g.spaceColumns() || number >= BodySpec.PER_SYSTEM ? -1 : number;
		}

		Cells cells = cells(g);
		int column = blockX / cells.size(), row = (-blockZ - 1 - g.homeSpaceDepth()) / cells.size();

		if (column >= cells.columns() || row >= cells.rows()) {
			return -1;
		}

		int system = 1 + row * cells.columns() + column;
		int dx = blockX - (column * cells.size() + cells.size() / 2), dz = blockZ + g.homeSpaceDepth() + row * cells.size() + cells.size() / 2;
		int[] slots = cells.slots();
		int half = cells.slot() / 2;

		for (int k = 0; k < slots.length / 2; k++) {
			if (dx >= slots[2 * k] - half && dx < slots[2 * k] + half && dz >= slots[2 * k + 1] - half && dz < slots[2 * k + 1] + half) {
				return system * BodySpec.PER_SYSTEM + k + 1;
			}
		}

		return system * BodySpec.PER_SYSTEM + OTHER_STAR;
	}

	/** Rows of orbiting plots there is room for. */
	private static int orbitingRows() {
		return WORLD_LIMIT / plotSize();
	}

	/**
	 * World X of an orbiting plot's middle, by its {@link OrbitingPlot#number() number}. Orbiting plots sit at negative
	 * x and non-negative z, which nothing else uses: home's in the first row, every other system's in a row of its own
	 * past home's columns.
	 */
	public static int orbitingOriginX(int number) {
		int size = plotSize(), system = Math.floorDiv(number, OrbitingPlot.PER_SYSTEM), index = Math.floorMod(number, OrbitingPlot.PER_SYSTEM);
		int column = system == 0 ? index : ORBITING_COLUMNS + index;
		return -column * size - size / 2;
	}

	/** World Y of every orbiting plot's middle. */
	public static int orbitingOriginY() {
		return geometry.orbitingCenterY();
	}

	/** World Z of an orbiting plot's middle, by its {@link OrbitingPlot#number() number}. */
	public static int orbitingOriginZ(int number) {
		int size = plotSize(), system = Math.floorDiv(number, OrbitingPlot.PER_SYSTEM);
		int row = system == 0 ? 0 : system - 1;
		return row * size + size / 2;
	}

	/**
	 * {@link OrbitingPlot#number() Number} of the orbiting plot containing this block column, or -1. As with
	 * {@link #bodyIndexAt}, it may not exist.
	 */
	public static int orbitingIndexAt(int blockX, int blockZ) {
		if (blockX >= 0 || blockZ < 0) {
			return -1;
		}

		int size = plotSize();
		int column = (-blockX - 1) / size, row = blockZ / size;

		if (row >= orbitingRows() || column >= 2 * ORBITING_COLUMNS) {
			return -1;
		}

		if (column < ORBITING_COLUMNS) {
			return row == 0 ? column : -1;
		}

		return (row + 1) * OrbitingPlot.PER_SYSTEM + column - ORBITING_COLUMNS;
	}

	public static void checkHalfWidth(int halfWidth) {
		if (halfWidth < 16 || halfWidth > MAX_HALF_WIDTH || halfWidth % 16 != 0) {
			throw new IllegalArgumentException(
					"Planet half-width must be a multiple of 16 between 16 and " + MAX_HALF_WIDTH + ", got " + halfWidth);
		}
	}
}
