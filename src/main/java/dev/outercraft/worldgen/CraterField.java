package dev.outercraft.worldgen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;

/**
 * A moon's craters, as pure math in the body's own coordinates: where each is, how big, and the
 * shape it gives the ground. Made once per moon from its seed.
 *
 * <p>Sizes follow the power law of real cratered worlds: craters wider than {@code R} number about
 * {@link #DENSITY} times {@code (largest / R)^2}, so many small ones and a few big ones. Their middles
 * are spread evenly over the cube's surface. Bigger craters are older: each crater is stamped over
 * the ground as the older ones left it, so small craters pock the floors and rims of big ones. A
 * crater is a bowl (big ones with a flat floor and a central peak), a raised rim and a blanket of
 * ejecta falling away outside it; inside, it takes the place of whatever was there.
 *
 * <p>Distances are straight lines between points of the cube's surface, so a crater near an edge
 * carries on over it, folded round the edge.
 */
public final class CraterField {
	/** The biggest crater's radius, as a share of the body's half-width. */
	static final double LARGEST = 0.3;
	/** The smallest crater's radius at 1x, in blocks (in bigger worlds the square root of the size times this). */
	static final double SMALLEST = 3;
	/** How crowded the craters are: craters with a radius over R number about this times (largest / R)^2. */
	static final double DENSITY = 4;
	/** From this share of the largest radius up, craters are complex (a flat floor and a central peak); from the second, a meteorite lies buried under the middle. */
	static final double COMPLEX = 0.4, METEORITE = 0.55;
	/** Ejecta reach this many radii from the middle. */
	public static final double EJECTA = 2;
	/** Out to this share of the radius a complex crater's floor is flat; within the second its central peak rises. */
	static final double FLAT = 0.35, PEAK_REACH = 0.18;
	/** How much of the small craters in a dark sea are kept: its lava is younger than the highlands round it. */
	static final double SEA_KEPT = 0.4;
	/** The share of craters young enough that their ejecta still lies bright round them, and how far out it shows, in radii. */
	static final double FRESH = 0.4, BRIGHT_EJECTA = 1.6;
	/** How wide a rim is, in radii either side of its crest. */
	static final double RIM_WIDTH = 0.22;

	/** Where in a crater a point of the surface is, for what the ground there is made of. */
	public enum Zone {
		/** Not in or near any crater. */
		PLAIN,
		/** On the bright blanket of rock thrown out round a fresh crater. */
		EJECTA,
		/** On a crater's inner wall or rim. */
		WALL,
		/** On a crater's floor. */
		FLOOR,
		/** On a complex crater's central peak. */
		PEAK
	}

	/**
	 * One crater.
	 *
	 * @param order its place from the oldest (and biggest), 0
	 * @param x the middle, a point of the cube's surface in body coordinates
	 * @param radius out to the crest of the rim, in blocks
	 * @param depth how far the floor lies below the ground round it
	 * @param rim how high the rim stands
	 * @param level the ground's height at the middle before the crater was made (relative to the nominal surface)
	 * @param meteorite the radius of the meteorite buried under the middle, or 0
	 */
	public record Crater(int order, double x, double y, double z, double radius, double depth, double rim, double level, boolean complex, double meteorite, boolean fresh,
			double ground) {
		/**
		 * The middle of its buried meteorite, in body coordinates: under the middle of the crater, with
		 * a block or two of rock over it.
		 */
		public Vector3d meteoriteCenter(int halfWidth, Vector3d out) {
			double height = halfWidth + ground - meteorite - 1.5;
			double k = height / CubeFace.height(x, y, z);
			return out.set(x * k, y * k, z * k);
		}

		/** A number in [0, 1) of its own, for choices about it (an icy floor, a diamond). */
		public double roll(long seed, int which) {
			return PlanetUnderground.unit(PlanetUnderground.hash(seed, order, which, 0x5C4A7E));
		}
	}

	/** Where a point is: in which zone of which crater (the newest one there), and how far out from its middle in radii. */
	public record Spot(Zone zone, @Nullable Crater crater, double out) {
		static final Spot PLAIN = new Spot(Zone.PLAIN, null, Double.POSITIVE_INFINITY);
	}

	/** Ground heights before craters, and how much of a dark sea a point is in, both as functions of a point of the cube's surface. */
	interface Ground {
		double at(double sx, double sy, double sz);
	}

	private final Crater[] craters;
	/** Craters (by order) whose reach touches each cube of {@link #cell} blocks, keyed by {@link #key}. */
	private final Long2ObjectOpenHashMap<int[]> index = new Long2ObjectOpenHashMap<>();
	private final double cell;
	private final double largest;

	CraterField(BodySpec body, Ground base, Ground sea) {
		this(body, base, sea, Surface.OLD);
	}

	/**
	 * How young a body's surface is, which says how many craters it keeps and how deep: an old one (a
	 * rocky moon's, a scorched world's) keeps them all; an icy moon's ice flows and heals over them,
	 * leaving a few shallow ones; a volcanic moon's lava buries nearly all of them.
	 *
	 * @param largest the biggest crater's radius, as a share of the body's half-width
	 * @param density how crowded they are (see {@link #DENSITY})
	 * @param depth how deep floors and how high rims are, as a share of an old surface's
	 */
	public record Surface(double largest, double density, double depth) {
		public static final Surface OLD = new Surface(LARGEST, DENSITY, 1);
		public static final Surface ICY = new Surface(0.2, 1.5, 0.45);
		public static final Surface VOLCANIC = new Surface(0.12, 0.6, 0.7);
	}

	CraterField(BodySpec body, Ground base, Ground sea, Surface surface) {
		int r = body.halfWidth();
		this.largest = surface.largest() * r;
		double smallest = Math.min(largest / 2, SMALLEST * Math.sqrt(body.scale()));
		this.cell = Math.max(8, 4 * smallest);
		int count = Math.max(1, (int) Math.round(surface.density() * (largest / smallest) * (largest / smallest)));
		SplittableRandom random = new SplittableRandom(body.seed() ^ 0xC7A7_E25L);
		double floor = (smallest / largest) * (smallest / largest);
		List<double[]> made = new ArrayList<>();

		for (int i = 0; i < count; i++) {
			// Every crater draws the same numbers whether or not it is kept, so one left out changes no other.
			double u = random.nextDouble(), a = random.nextDouble() * 2 - 1, b = random.nextDouble() * 2 - 1, keep = random.nextDouble();
			CubeFace face = CubeFace.ALL[random.nextInt(6)];
			// The first is the largest, so every moon has one big crater; the rest follow the power law.
			double radius = i == 0 ? largest : smallest / Math.sqrt(floor + (1 - floor) * u);
			double cx = face.localToBody().applyX(a * r, r, b * r), cy = face.localToBody().applyY(a * r, r, b * r), cz = face.localToBody().applyZ(a * r, r, b * r);

			if (radius < COMPLEX * largest && keep > SEA_KEPT && sea.at(cx, cy, cz) > 0.5) {
				continue;
			}

			made.add(new double[] {cx, cy, cz, radius});
		}

		made.sort((p, q) -> Double.compare(q[3], p[3]));
		this.craters = new Crater[made.size()];
		Map<Long, List<Integer>> lists = new HashMap<>();

		for (int i = 0; i < craters.length; i++) {
			double[] p = made.get(i);
			double radius = p[3];
			double complexity = smoothstep(0.7 * COMPLEX * largest, 1.3 * COMPLEX * largest, radius);
			// Small craters are deep bowls; big ones shallower for their size, with lower rims.
			double depth = surface.depth() * radius * (0.4 - 0.16 * complexity), rim = surface.depth() * radius * (0.13 - 0.03 * complexity);
			// The ground at its middle as the older craters (all indexed so far) left it.
			double level = base.at(p[0], p[1], p[2]);
			List<Integer> older = lists.get(key((long) Math.floor(p[0] / cell), (long) Math.floor(p[1] / cell), (long) Math.floor(p[2] / cell)));

			if (older != null) {
				for (int j : older) {
					level = stamp(craters[j], p[0], p[1], p[2], level);
				}
			}

			double meteorite = radius >= METEORITE * largest ? Math.clamp(0.12 * radius, 1.6, 4.5) : 0;
			boolean fresh = PlanetUnderground.unit(PlanetUnderground.hash(body.seed(), i, 0xF7E5, 0)) < FRESH;
			craters[i] = new Crater(i, p[0], p[1], p[2], radius, depth, rim, level, radius >= COMPLEX * largest, meteorite, fresh, level);
			double reach = EJECTA * radius;

			for (long kx = (long) Math.floor((p[0] - reach) / cell); kx <= (long) Math.floor((p[0] + reach) / cell); kx++) {
				for (long ky = (long) Math.floor((p[1] - reach) / cell); ky <= (long) Math.floor((p[1] + reach) / cell); ky++) {
					for (long kz = (long) Math.floor((p[2] - reach) / cell); kz <= (long) Math.floor((p[2] + reach) / cell); kz++) {
						lists.computeIfAbsent(key(kx, ky, kz), k -> new ArrayList<>()).add(i);
					}
				}
			}
		}

		lists.forEach((k, list) -> index.put(k, list.stream().mapToInt(Integer::intValue).toArray()));

		// A meteorite lies under its crater's middle as every crater left it, so younger craters that
		// came down on it never leave it hanging in the air.
		for (int i = 0; i < craters.length; i++) {
			Crater c = craters[i];

			if (c.meteorite > 0) {
				double ground = heightAt(c.x, c.y, c.z, base.at(c.x, c.y, c.z));
				craters[i] = new Crater(c.order, c.x, c.y, c.z, c.radius, c.depth, c.rim, c.level, c.complex, c.meteorite, c.fresh, ground);
			}
		}
	}

	/** Every crater, oldest (and biggest) first. */
	public List<Crater> craters() {
		return Arrays.asList(craters);
	}

	/** The biggest crater. */
	public Crater biggest() {
		return craters[0];
	}

	/** The highest any rim stands. */
	public double highestRim() {
		return craters.length == 0 ? 0 : craters[0].rim();
	}

	/** The deepest any floor lies below the ground round it. */
	public double deepest() {
		return craters.length == 0 ? 0 : craters[0].depth();
	}

	/** The ground's height at a point of the cube's surface, given its height there before any crater. */
	public double heightAt(double sx, double sy, double sz, double before) {
		int[] near = index.get(key((long) Math.floor(sx / cell), (long) Math.floor(sy / cell), (long) Math.floor(sz / cell)));
		double h = before;

		if (near != null) {
			for (int i : near) {
				h = stamp(craters[i], sx, sy, sz, h);
			}
		}

		return h;
	}

	/** The ground after one crater is made, where it was {@code h}. */
	private static double stamp(Crater c, double sx, double sy, double sz, double h) {
		double dx = sx - c.x, dy = sy - c.y, dz = sz - c.z, d2 = dx * dx + dy * dy + dz * dz, reach = EJECTA * c.radius;

		if (d2 >= reach * reach) {
			return h;
		}

		double x = Math.sqrt(d2) / c.radius;

		if (x >= 1) {
			// Ejecta: thick at the rim, thinning to nothing at its reach.
			return h + c.rim * (Math.pow(x, -4) - 1.0 / 16) / (1 - 1.0 / 16);
		}

		// A small crater is a bowl dug into the ground as it was, slope and all. A big one's floor is a
		// level sheet of melt that takes the place of what was there, meeting the old ground up its walls.
		double rim = c.rim * Math.exp(-((x - 1) / RIM_WIDTH) * ((x - 1) / RIM_WIDTH));

		if (!c.complex) {
			return h + (1 - smoothstep(0.8, 1, x)) * bowl(c, x) + rim;
		}

		double inside = 1 - smoothstep(FLAT, 1, x);
		return inside * (c.level + bowl(c, x)) + (1 - inside) * h + rim;
	}

	/**
	 * How a fresh small crater changes the ground this many radii from its middle (live impacts dig
	 * these): a bowl {@link #FRESH_DEPTH} radii deep inside, a rim {@link #FRESH_RIM} radii high at its
	 * edge, and ejecta thinning outside it to nothing at {@link #EJECTA} radii: the shape of the small
	 * craters moons are made with, a little deeper, being fresh.
	 */
	public static double freshCrater(double x, double radius) {
		double rim = FRESH_RIM * radius;

		if (x >= EJECTA) {
			return 0;
		}

		if (x >= 1) {
			return rim * (Math.pow(x, -4) - 1.0 / 16) / (1 - 1.0 / 16);
		}

		return -(1 - smoothstep(0.8, 1, x)) * FRESH_DEPTH * radius * (1 - x * x) + rim * Math.exp(-((x - 1) / RIM_WIDTH) * ((x - 1) / RIM_WIDTH));
	}

	/** A fresh small crater's depth and rim, in radii. */
	public static final double FRESH_DEPTH = 0.5, FRESH_RIM = 0.15;

	/** The bowl's height below the ground round the crater, this many radii out. */
	private static double bowl(Crater c, double x) {
		if (!c.complex) {
			return -c.depth * (1 - x * x);
		}

		double wall = x < FLAT ? 1 : 1 - ((x - FLAT) / (1 - FLAT)) * ((x - FLAT) / (1 - FLAT));
		double peak = x < PEAK_REACH ? 0.55 * c.depth * (1 - x / PEAK_REACH) * (1 - x / PEAK_REACH) : 0;
		return -c.depth * wall + peak;
	}

	/** Where a point of the cube's surface is among the craters: the newest one it is inside, else the newest fresh one whose bright ejecta it is on. */
	public Spot spotAt(double sx, double sy, double sz) {
		int[] near = index.get(key((long) Math.floor(sx / cell), (long) Math.floor(sy / cell), (long) Math.floor(sz / cell)));

		if (near == null) {
			return Spot.PLAIN;
		}

		for (int k = near.length - 1; k >= 0; k--) {
			Crater c = craters[near[k]];
			double x = distance(c, sx, sy, sz) / c.radius;

			if (x < 1) {
				Zone zone = c.complex ? x < PEAK_REACH ? Zone.PEAK : x < FLAT + 0.1 ? Zone.FLOOR : Zone.WALL : x < 0.6 ? Zone.FLOOR : Zone.WALL;
				return new Spot(zone, c, x);
			}
		}

		for (int k = near.length - 1; k >= 0; k--) {
			Crater c = craters[near[k]];
			double x = distance(c, sx, sy, sz) / c.radius;

			if (c.fresh && x < BRIGHT_EJECTA) {
				return new Spot(Zone.EJECTA, c, x);
			}
		}

		return Spot.PLAIN;
	}

	/** The crater with a meteorite whose middle is within {@code within} blocks of a point of the cube's surface, if any. */
	public @Nullable Crater meteoriteNear(double sx, double sy, double sz, double within) {
		int[] near = index.get(key((long) Math.floor(sx / cell), (long) Math.floor(sy / cell), (long) Math.floor(sz / cell)));

		if (near == null) {
			return null;
		}

		for (int i : near) {
			Crater c = craters[i];

			if (c.meteorite > 0 && distance(c, sx, sy, sz) < c.meteorite + within) {
				return c;
			}
		}

		return null;
	}

	private static double distance(Crater c, double sx, double sy, double sz) {
		double dx = sx - c.x, dy = sy - c.y, dz = sz - c.z;
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	private static long key(long x, long y, long z) {
		return (x & 0x1FFFFF) << 42 | (y & 0x1FFFFF) << 21 | (z & 0x1FFFFF);
	}

	private static double smoothstep(double from, double to, double x) {
		double t = Math.max(0, Math.min(1, (x - from) / (to - from)));
		return t * t * (3 - 2 * t);
	}
}
