package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntConsumer;

import org.joml.Matrix3dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.galaxy.Galaxy;

/**
 * Between the stars (Phases 7c to 7c.3): home's part of the galaxy laid out in the world's −x, −z quarter at full
 * size, {@link #PER_PARSEC} blocks to a parsec, in space's own axes (the same as every body's space). There are no
 * blocks here.
 *
 * <p>A star's space is its sphere here (Phase 7c.3), out to its system's edge ({@link PlotLayout.Geometry#spaceRadius},
 * 2.5 parsecs at 1x), round the star's {@link #place}: leaving a system or coming into one moves nothing, it only
 * changes which star's space one is in. No two spheres meet ({@link Galaxy#apartFor}). Nearest neighbors are some
 * 300,000 to 800,000 blocks apart, a real journey with a Thruster and its fuel.
 *
 * <p>Home's star is at ({@link #HOME_X}, {@link #HOME_Y}, {@link #HOME_Z}). The systems whose spheres fit within the
 * quarter, the heights the game allows and clear of where blocks can be, can be flown to ({@link #reachable}): they
 * are the galaxy's first numbers ({@link #order}), and the only systems there are; the galaxy's other stars are only
 * drawn in the sky.
 */
public final class Interstellar {
	/**
	 * Blocks to a parsec out here, at every size: a 1x system's edge is 2.5 parsecs from its star; bigger worlds' systems
	 * are bigger, and their stars are farther apart ({@link Galaxy#apartFor}).
	 */
	public static final double PER_PARSEC = 48_000;
	/** Home's star's place out here: in the middle of the quarter, a little above the blocks' heights. */
	public static final double HOME_X = -15_000_000, HOME_Y = 2_000_000, HOME_Z = -15_000_000;
	/** Where a system's whole sphere must be, to be flown to: in the quarter, clear of its sides, within the heights allowed. */
	static final double LOW_X = -29_500_000, HIGH_X = -500_000, LOW_Y = -PlotLayout.TOP, HIGH_Y = PlotLayout.TOP;
	/** How far from y 0 a sphere must keep, clear of the heights where blocks can be. */
	static final double CLEAR_Y = 8192;
	/**
	 * How near a system's place (in edges) it is drawn from out here as itself, fading in from {@link #FADE_SPHERES} as
	 * the sky's point for it fades out; and how near a client is told of its system, to be ready to draw and go into it.
	 */
	public static final double DRAWN_SPHERES = 4, FADE_SPHERES = 2, TOLD_SPHERES = 5;

	private static final Map<Galaxy, Interstellar> MAPS = new ConcurrentHashMap<>();

	private final Galaxy galaxy;
	/** How many systems can be flown to: numbers 0 up to this. */
	private final int count;
	/** Every reachable system's star's place out here, x, y, z after one another, in whole blocks. */
	private final double[] places;
	private final double edge;
	/** The reachable systems by cell of a grid {@link #cell} across: the numbers in each. */
	private final Map<Long, int[]> grid = new HashMap<>();
	private final double cell;

	private Interstellar(Galaxy galaxy) {
		this.galaxy = galaxy;
		this.edge = galaxy.edge();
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

	/** Blocks to a parsec out here. */
	public static double perParsec() {
		return PER_PARSEC;
	}

	/**
	 * The order a galaxy's systems are numbered in, for systems whose edges are so far from their stars: how many can be
	 * flown to, then the catalog's indices, home first, then those that can be flown to and then the others, each nearest
	 * home first. Those that can are those whose spheres fit ({@link #fits}) and meet none nearer home that can, up to
	 * {@code room} of them (home's counted).
	 */
	public static int[] order(List<Galaxy.StarSystem> catalog, Matrix3dc toSpace, double edge, int room) {
		int n = catalog.size();
		Vector3d home = catalog.getFirst().position(new Vector3d());
		double[] distance = new double[n];
		Integer[] byDistance = new Integer[n - 1];

		for (int i = 1; i < n; i++) {
			distance[i] = catalog.get(i).position(new Vector3d()).distance(home);
			byDistance[i - 1] = i;
		}

		Arrays.sort(byDistance, (a, b) -> Double.compare(distance[a], distance[b]));
		boolean[] reachable = new boolean[n];
		Map<Long, List<Vector3d>> taken = new HashMap<>();
		double cell = 2 * edge;
		Vector3d at = new Vector3d();
		worldPlace(toSpace, home, catalog.getFirst().position(new Vector3d()), at);
		taken.computeIfAbsent(key(Math.floorDiv((long) at.x, (long) cell), Math.floorDiv((long) at.y, (long) cell), Math.floorDiv((long) at.z, (long) cell)),
				k -> new ArrayList<>()).add(new Vector3d(at));
		int found = 1;

		for (int i : byDistance) {
			if (found >= room) {
				break;
			}

			worldPlace(toSpace, home, catalog.get(i).position(new Vector3d()), at);

			if (!fits(at, edge)) {
				continue;
			}

			long cx = Math.floorDiv((long) at.x, (long) cell), cy = Math.floorDiv((long) at.y, (long) cell), cz = Math.floorDiv((long) at.z, (long) cell);
			boolean clear = true;

			for (long dx = -1; dx <= 1 && clear; dx++) {
				for (long dy = -1; dy <= 1 && clear; dy++) {
					for (long dz = -1; dz <= 1 && clear; dz++) {
						for (Vector3d other : taken.getOrDefault(key(cx + dx, cy + dy, cz + dz), List.of())) {
							if (other.distanceSquared(at) <= cell * cell) {
								clear = false;
								break;
							}
						}
					}
				}
			}

			if (clear) {
				reachable[i] = true;
				taken.computeIfAbsent(key(cx, cy, cz), k -> new ArrayList<>()).add(new Vector3d(at));
				found++;
			}
		}

		int[] order = new int[n + 1];
		order[0] = found;
		order[1] = 0;
		int k = 2;

		for (int i : byDistance) {
			if (reachable[i]) {
				order[k++] = i;
			}
		}

		for (int i : byDistance) {
			if (!reachable[i]) {
				order[k++] = i;
			}
		}

		return order;
	}

	/** Where a place in the galaxy (parsecs, the galaxy's axes) is out here, home's star at its place. */
	private static Vector3d worldPlace(Matrix3dc toSpace, Vector3dc home, Vector3d inGalaxy, Vector3d into) {
		toSpace.transform(inGalaxy.sub(home), into);
		into.mul(PER_PARSEC).add(HOME_X, HOME_Y, HOME_Z);
		return into.set(Math.round(into.x), Math.round(into.y), Math.round(into.z));
	}

	/** Whether a sphere this big round this place is within the quarter, the heights allowed, and clear of the blocks' heights. */
	public static boolean fits(Vector3dc place, double edge) {
		return place.x() - edge > LOW_X && place.x() + edge < HIGH_X && place.z() - edge > LOW_X && place.z() + edge < HIGH_X && place.y() - edge > LOW_Y
				&& place.y() + edge < HIGH_Y && Math.abs(place.y()) - edge > CLEAR_Y;
	}

	/** How far a system's edge is from its star, and so its sphere out here. */
	public double edge() {
		return edge;
	}

	/** This map's blocks to a parsec. */
	public double blocksPerParsec() {
		return PER_PARSEC;
	}

	/** Whether a system can be flown to (is a system at all, not only a star in the sky). */
	public boolean reachable(int system) {
		return system >= 0 && system < count;
	}

	/** How many systems can be flown to: numbers 0 (home) up to this. */
	public int count() {
		return count;
	}

	/** Whether a place is in interstellar space's quarter of the world: between the stars, or in a star's space. */
	public static boolean isIn(double x, double z) {
		return x < 0 && z < 0;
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

	/** Where a place in the galaxy (parsecs, the galaxy's axes) is out here: home's star at its place. */
	public Vector3d toWorld(Vector3dc inGalaxy, Vector3d into) {
		galaxy.toSpace().transform(new Vector3d(inGalaxy).sub(galaxy.home().position(new Vector3d())), into);
		return into.mul(PER_PARSEC).add(HOME_X, HOME_Y, HOME_Z);
	}

	/** Where a place out here is in the galaxy: parsecs, in the galaxy's axes. */
	public Vector3d galaxyAt(double x, double y, double z, Vector3d into) {
		into.set(x - HOME_X, y - HOME_Y, z - HOME_Z).div(PER_PARSEC);
		return galaxy.toSpace().transformTranspose(into).add(galaxy.home().position(new Vector3d()));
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

			double score = Math.acos(Math.min(cos, 1)) / most + length / (SIGHTS_REACH * edge);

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
