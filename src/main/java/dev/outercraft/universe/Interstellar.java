package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.galaxy.Galaxy;

/**
 * Between the stars (Phases 7c to 7c.4): the whole galaxy at the scale of the whole world (Phase 7c.4), its disk lying
 * flat in a circle round the world's middle out to {@link #REACH}, {@link PlotLayout.Geometry#blocksPerParsec} blocks to
 * a parsec (some 1,980), its middle at y 0 and its black hole at (0, 0, 0). There are no blocks here, not even at the
 * blocks' heights; above it are the planets' and moons' spaces, and round it, in the corners, the systems' blocks.
 *
 * <p>A star's space is its sphere here (Phase 7c.3), out to its system's edge ({@link PlotLayout.Geometry#spaceRadius},
 * 120,000 blocks at 1x), round the star's {@link #place}: leaving a system or coming into one moves nothing, it only
 * changes which star's space one is in. No two spheres meet. Every star of the galaxy is a system that can be flown to,
 * packed as close as that allows (see {@link Galaxy}): nearest neighbors are some 300,000 blocks apart at 1x.
 */
public final class Interstellar {
	/** How far from the world's middle (across, in x and z) between the stars reaches: the galaxy's circle. */
	public static final double REACH = PlotLayout.WORLD_LIMIT;
	/** How far above and below y 0 the galaxy's stars' spheres reach at most, and where everything is held in. */
	public static final double TOP = 6_000_000;
	/** How far within the galaxy's edges ({@link #REACH} across, {@link #TOP} up and down) everything is held. */
	public static final double HELD = 2048;
	/**
	 * How near a system's place (in edges) it is drawn from out here as itself, fading in from {@link #FADE_SPHERES} as
	 * the sky's point for it fades out; and how near a client is told of its system, to be ready to draw and go into it.
	 */
	public static final double DRAWN_SPHERES = 4, FADE_SPHERES = 2, TOLD_SPHERES = 5;

	private static final Map<Galaxy, Interstellar> MAPS = new ConcurrentHashMap<>();

	private final Galaxy galaxy;
	/** How many systems can be flown to: numbers 0 up to this, every one of the galaxy's. */
	private final int count;
	/** Every system's star's place out here, x, y, z after one another, in whole blocks. */
	private final double[] places;
	private final double edge;
	private final double perParsec;
	/** The systems by cell of a grid {@link #cell} across: the numbers in each. */
	private final Map<Long, int[]> grid = new HashMap<>();
	private final double cell;
	/** The black hole at the galaxy's center, out here: the world's middle (see {@link GalacticCenter}). */
	private static final Vector3dc BLACK_HOLE = new Vector3d();

	private Interstellar(Galaxy galaxy) {
		this.galaxy = galaxy;
		this.edge = galaxy.edge();
		this.perParsec = galaxy.blocksPerParsec();
		this.count = galaxy.reachable();
		this.places = new double[3 * count];
		this.cell = 2 * edge;
		Vector3d p = new Vector3d();
		Map<Long, List<Integer>> cells = new HashMap<>();

		for (int i = 0; i < count; i++) {
			toWorld(galaxy.systems().get(i).position(new Vector3d()), p);
			p.set(Math.round(p.x), Math.round(p.y), Math.round(p.z));
			places[3 * i] = p.x;
			places[3 * i + 1] = p.y;
			places[3 * i + 2] = p.z;
			cells.computeIfAbsent(key(cellOf(p.x), cellOf(p.y), cellOf(p.z)), k -> new ArrayList<>(2)).add(i);
		}

		cells.forEach((k, list) -> grid.put(k, list.stream().mapToInt(Integer::intValue).toArray()));
	}

	/** Interstellar space for the galaxy of a world's star systems. */
	public static Interstellar of(Universe universe) {
		return of(Galaxy.of(universe));
	}

	/** Interstellar space for the galaxy with this seed, in a world of this size and orbit size. */
	public static Interstellar of(long galaxySeed, double scale, double orbits) {
		return of(Galaxy.of(galaxySeed, scale, orbits));
	}

	public static Interstellar of(Galaxy galaxy) {
		return MAPS.computeIfAbsent(galaxy, Interstellar::new);
	}

	/** Where the black hole at the galaxy's center is out here (Phase 7e): see {@link GalacticCenter}. */
	public Vector3dc blackHole() {
		return BLACK_HOLE;
	}

	/** How far a system's edge is from its star, and so its sphere out here. */
	public double edge() {
		return edge;
	}

	/** This map's blocks to a parsec. */
	public double blocksPerParsec() {
		return perParsec;
	}

	/** Whether a system can be flown to (is a system at all, not only a star in the sky). */
	public boolean reachable(int system) {
		return system >= 0 && system < count;
	}

	/** How many systems can be flown to: numbers 0 (home) up to this. */
	public int count() {
		return count;
	}

	/**
	 * Whether a place is between the stars, or in a star's space: over the galaxy's circle, below the planets' and moons'
	 * spaces and above as far below.
	 */
	public static boolean isIn(double x, double y, double z) {
		return x * x + z * z < REACH * REACH && Math.abs(y) < PlotLayout.SPACE_FLOOR;
	}

	/** Whether a column is over the galaxy's circle: between the stars, or in the planets' and moons' spaces above it. */
	public static boolean over(double x, double z) {
		return x * x + z * z < REACH * REACH;
	}

	/** Whether a place is past the galaxy's edges, where everything is held ({@link #HELD} within them). */
	public static boolean pastTheEdges(double x, double y, double z) {
		double r = REACH - HELD;
		return x * x + z * z > r * r || Math.abs(y) > TOP - HELD;
	}

	public Galaxy galaxy() {
		return galaxy;
	}

	/** Where a system's star is out here, in whole blocks: its space's origin. Only for one that can be flown to. */
	public Vector3d place(int system, Vector3d into) {
		return into.set(places[3 * system], places[3 * system + 1], places[3 * system + 2]);
	}

	/** {@link #place(int, Vector3d)} in a new vector. */
	public Vector3d place(int system) {
		return place(system, new Vector3d());
	}

	/** Where a place in the galaxy (parsecs, the galaxy's axes) is out here: its center at the world's middle. */
	public Vector3d toWorld(Vector3dc inGalaxy, Vector3d into) {
		return galaxy.toSpace().transform(inGalaxy, into).mul(perParsec);
	}

	/** Where a place out here is in the galaxy: parsecs, in the galaxy's axes. */
	public Vector3d galaxyAt(double x, double y, double z, Vector3d into) {
		into.set(x, y, z).div(perParsec);
		return galaxy.toSpace().transformTranspose(into);
	}

	/** The system whose sphere (its star's space) a place out here is in, out to its edge; -1 if none. */
	public int within(double x, double y, double z) {
		int[] best = {-1};
		double[] nearest = {edge * edge};
		near(x, y, z, edge, i -> {
			double d = distanceSquared(i, x, y, z);

			if (d <= nearest[0]) {
				nearest[0] = d;
				best[0] = i;
			}
		});
		return best[0];
	}

	/** Each system whose star is within {@code reach} of a place out here (and perhaps some a little farther). */
	public void near(double x, double y, double z, double reach, IntConsumer each) {
		long r = (long) Math.ceil(reach / cell);
		long cx = cellOf(x), cy = cellOf(y), cz = cellOf(z);

		for (long dx = -r; dx <= r; dx++) {
			for (long dy = -r; dy <= r; dy++) {
				for (long dz = -r; dz <= r; dz++) {
					int[] here = grid.get(key(cx + dx, cy + dy, cz + dz));

					if (here != null) {
						for (int i : here) {
							each.accept(i);
						}
					}
				}
			}
		}
	}

	/** The nearest system to a place out here; -1 if none can be flown to. */
	public int nearest(double x, double y, double z) {
		// Look round the place, ever farther; past some way, every one.
		for (double reach = 4 * edge; reach <= 64 * edge; reach *= 2) {
			int[] best = {-1};
			double[] nearest = {reach * reach};
			near(x, y, z, reach, i -> {
				double d = distanceSquared(i, x, y, z);

				if (d < nearest[0]) {
					nearest[0] = d;
					best[0] = i;
				}
			});

			if (best[0] >= 0) {
				return best[0];
			}
		}

		int best = -1;
		double nearest = Double.POSITIVE_INFINITY;

		for (int i = 0; i < count; i++) {
			double d = distanceSquared(i, x, y, z);

			if (d < nearest) {
				nearest = d;
				best = i;
			}
		}

		return best;
	}

	private double distanceSquared(int i, double x, double y, double z) {
		double dx = places[3 * i] - x, dy = places[3 * i + 1] - y, dz = places[3 * i + 2] - z;
		return dx * dx + dy * dy + dz * dz;
	}

	/** In {@link #inSights}, how far (in edges) counts as much against a star as being at the edge of one's sights. */
	static final double SIGHTS_REACH = 20;

	/**
	 * The system in one's sights from a place out here, within {@code most} radians of straight ahead; -1 if none. Of
	 * those, the one nearest straight ahead counting its distance too, so that a star close by just off the crosshair is
	 * named before one far off right on it. Not the one whose space one is in.
	 */
	public int inSights(Vector3dc from, Vector3dc ahead, double most) {
		int best = -1, inside = within(from.x(), from.y(), from.z());
		double cosMost = Math.cos(most), bestScore = Double.POSITIVE_INFINITY;
		Vector3d look = new Vector3d(ahead).normalize();

		for (int i = 0; i < count; i++) {
			double dx = places[3 * i] - from.x(), dy = places[3 * i + 1] - from.y(), dz = places[3 * i + 2] - from.z();
			double length = Math.sqrt(dx * dx + dy * dy + dz * dz);

			if (i == inside || length < 1e-6) {
				continue;
			}

			double cos = (dx * look.x + dy * look.y + dz * look.z) / length;

			if (cos < cosMost) {
				continue;
			}

			// Its distance alone already scores it worse than the best: no need to work out its angle (the performance pass, 2026-12-19).
			double byDistance = length / (SIGHTS_REACH * edge);

			if (byDistance >= bestScore) {
				continue;
			}

			double score = Math.acos(Math.min(cos, 1)) / most + byDistance;

			if (score < bestScore) {
				bestScore = score;
				best = i;
			}
		}

		return best;
	}

	/** The system out here nearest the place, or null when nothing can be gone into. */
	public Galaxy.@Nullable StarSystem nearestSystem(double x, double y, double z) {
		int n = nearest(x, y, z);
		return n < 0 ? null : galaxy.systems().get(n);
	}

	private long cellOf(double v) {
		return (long) Math.floor(v / cell);
	}

	private static long key(long x, long y, long z) {
		return (x & 0x1FFFFF) << 42 | (y & 0x1FFFFF) << 21 | (z & 0x1FFFFF);
	}
}
