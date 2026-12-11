package dev.outercraft.galaxy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Matrix3d;
import org.joml.Matrix3dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Ecliptic;
import dev.outercraft.universe.Universe;

/**
 * The galaxy round the solar system (Phase 7a, asked for on 2026-11-21): a catalog of star systems worked out
 * from the world, a barred spiral disk round a black hole at its center, with home partway out along an arm.
 * Every star drawn in the night sky is one of these systems (7b on makes them real places to go).
 *
 * <p>Positions are in parsecs in the galaxy's own axes, from its center: the disk lies in x and z, with y
 * its north. {@link #toSpace()} turns those axes into space's (the axes the solar system's orbits are worked
 * out in), with the disk tilted against the solar system's plane as the real Milky Way is against ours.
 *
 * <p>The same galaxy comes from the same world on the server and on every client: it is worked out from the
 * home star's own seed (sent to clients, unlike the world seed) and the world's size, which sets how many
 * systems there are (bigger worlds' systems take more room, so fewer fit; see the plan's Phase 7).
 */
public final class Galaxy {
	/** How far the disk reaches from the center, in parsecs. */
	public static final double RADIUS = 15_000;
	/** How quickly the disk thins out going out from the center (its scale length). */
	static final double DISK_SCALE = 0.3 * RADIUS;
	/** How thick the disk of stars is (its scale height). */
	static final double THICKNESS = 0.012 * RADIUS;
	/** The dust lies in a thinner layer than the stars, so it shows as a dark lane along the band. */
	static final double DUST_THICKNESS = 0.35 * THICKNESS;
	/** Half the length of the central bar, and how far out the arms leave it. */
	static final double BAR = 0.2 * RADIUS;
	/** How tightly the arms wind (the angle between an arm and a circle round the center). */
	static final double PITCH = Math.toRadians(13);
	/** How wide an arm is, across. */
	static final double ARM_WIDTH = 0.045 * RADIUS;
	/** The arms, two strong ones from the ends of the bar and two weaker ones between them. */
	static final double[] ARM_STRENGTH = {1, 0.55, 1, 0.55};
	/** How far from the center home is, as a share of the radius. */
	static final double HOME_RADIUS = 0.53;
	/** How much the dust dims the core seen from home, along the plane (in optical depths: e to the minus this). */
	static final double CORE_DEPTH = 3.2;
	/** The angle between the galaxy's plane and the solar system's (the real Milky Way's is about 60 degrees). */
	static final double INCLINATION = Math.toRadians(60);
	/** Of the systems, how many are in the bulge and bar round the center; and of the disk's, how many keep to its arms. */
	static final double BULGE_SHARE = 0.12, ARM_SHARE = 0.6;
	/**
	 * Of the systems, how many are home's neighbors, within {@link #NEIGHBORHOOD} of it: as in the real sky,
	 * most stars you can see are near ones, all round the sky, not only along the band (asked for on
	 * 2026-12-08: "I want the sky full of stars").
	 */
	static final double NEIGHBOR_SHARE = 0.6;
	/** How far home's neighborhood reaches across the disk (above and below it, as far as the disk's stars do). */
	static final double NEIGHBORHOOD = 1.5 * THICKNESS;
	/**
	 * How near one another (parsecs) systems are at most in a world whose systems' edges are so many blocks from their
	 * stars (Phase 7c.2): out between the stars each system is full size ({@code Interstellar.PER_PARSEC} blocks to a
	 * parsec), and no two may meet. About 6 at 1x.
	 */
	public static double apartFor(double edge) {
		return 2 * edge / dev.outercraft.universe.Interstellar.PER_PARSEC + 1;
	}

	/** The smallest systems' edge, 1x's: what a galaxy is laid out for when no world's size is given. */
	public static final double EDGE = 120_000;

	/**
	 * How many systems every world's galaxy has (chosen on 2026-12-10, "go all out"): with the spaces of other systems'
	 * bodies stacked by height (Phase 7c.3), room in the world no longer limits them, only how many whole systems fit
	 * between the stars ({@link dev.outercraft.universe.Interstellar}): some 25,000 at the default size.
	 */
	public static final int COUNT = 48_000;

	/** Kinds of star, each with its range of surface temperature (kelvin), brightness and mass (the sun's), and how common it is. */
	public enum Kind {
		RED_DWARF(2600, 3800, 0.0008, 0.07, 0.08, 0.55, 0.70, 0.66),
		ORANGE_DWARF(3900, 5200, 0.08, 0.6, 0.6, 0.85, 0.13, 0.18),
		YELLOW_DWARF(5300, 6000, 0.6, 1.5, 0.85, 1.1, 0.08, 0.05),
		WHITE(6000, 7500, 1.5, 6, 1.1, 1.5, 0.04, 0.01),
		BLUE_WHITE(7500, 10_000, 6, 40, 1.5, 2.5, 0.02, 0),
		BLUE_GIANT(10_000, 35_000, 100, 50_000, 3, 30, 0.008, 0),
		RED_GIANT(3300, 4800, 50, 1000, 0.9, 2.5, 0.022, 0.10);

		public final double coolest, hottest, faintest, brightest, lightest, heaviest;
		/** Shares among the disk's systems and among the bulge's (old stars only there: no blue giants). */
		final double diskShare, bulgeShare;

		Kind(double coolest, double hottest, double faintest, double brightest, double lightest, double heaviest, double diskShare, double bulgeShare) {
			this.coolest = coolest;
			this.hottest = hottest;
			this.faintest = faintest;
			this.brightest = brightest;
			this.lightest = lightest;
			this.heaviest = heaviest;
			this.diskShare = diskShare;
			this.bulgeShare = bulgeShare;
		}

		/** What a star of this kind is called, as in "a red dwarf". */
		public String withArticle() {
			return switch (this) {
				case RED_DWARF -> "a red dwarf";
				case ORANGE_DWARF -> "an orange dwarf";
				case YELLOW_DWARF -> "a yellow dwarf";
				case WHITE -> "a white star";
				case BLUE_WHITE -> "a blue-white star";
				case BLUE_GIANT -> "a blue giant";
				case RED_GIANT -> "a red giant";
			};
		}

		/** Whether stars of this kind are young: they keep to the arms, where stars form. */
		public boolean young() {
			return this == BLUE_GIANT || this == BLUE_WHITE;
		}
	}

	/**
	 * A star system in the catalog: where it is (parsecs, the galaxy's axes), its star's kind, surface
	 * temperature (kelvin), brightness and mass (the sun's). Number 0 is home.
	 */
	public record StarSystem(int index, double x, double y, double z, Kind kind, double temperature, double luminosity, double mass) {
		public Vector3d position(Vector3d into) {
			return into.set(x, y, z);
		}

		/** The star's radius, in the sun's, from its brightness and temperature. */
		public double radius() {
			double t = 5772 / temperature;
			return Math.sqrt(luminosity) * t * t;
		}
	}

	/** A system as seen from somewhere: its direction (the galaxy's axes), distance (parsecs), and the light reaching there (the sun's at 1 parsec), dimmed by dust. */
	public record SkyStar(StarSystem system, Vector3dc direction, double distance, double flux) {
	}

	private record Key(long seed, int count, double edge, int room) {
	}

	private static final Map<Key, Galaxy> CACHE = new ConcurrentHashMap<>();

	private final long seed;
	private final double barAngle;
	private final double[] armPhase = new double[ARM_STRENGTH.length];
	private final List<StarSystem> systems;
	private final Matrix3d toSpace;
	/** Dust's optical depth per parsec at a dust density of 1. */
	private final double dustScale;

	/** How near one another systems are at most, parsecs. */
	private final double apart;
	/** How far its systems' edges are from their stars, in blocks (their spheres between the stars). */
	private final double edge;
	/** How many systems can be flown to: the first ones, after home (see {@link dev.outercraft.universe.Interstellar}). */
	private final int reachable;

	private Galaxy(long seed, int count, double edge, int room) {
		double apart = apartFor(edge);
		this.apart = apart;
		this.edge = edge;
		this.seed = seed;
		Random random = new Random(seed);
		barAngle = random.nextDouble() * Math.PI;

		for (int k = 0; k < armPhase.length; k++) {
			armPhase[k] = barAngle + k * Math.PI / 2;
		}

		toSpace = orientation(random);
		List<StarSystem> list = new ArrayList<>(count);
		// Home: partway out along a strong arm, a little above the middle of the disk, a sun.
		double r = HOME_RADIUS * RADIUS, theta = armAngle(0, r) + 0.6 * ARM_WIDTH / r;
		list.add(new StarSystem(0, r * Math.cos(theta), 0.0015 * RADIUS, r * Math.sin(theta), Kind.YELLOW_DWARF, 5772, 1, 1));

		// No two nearer than apart: drawn again where one would be (but not forever, should there be no room).
		Map<Long, List<StarSystem>> grid = new HashMap<>();
		clear(grid, list.getFirst(), apart, true);
		int tries = 0;

		while (list.size() < count) {
			StarSystem next = random.nextDouble() < NEIGHBOR_SHARE ? neighbor(list.size(), list.getFirst(), random) : place(list.size(), random);

			if (clear(grid, next, apart, ++tries > 1000)) {
				list.add(next);
				tries = 0;
			}
		}

		// Numbered outward from home, the systems that can be flown to first (Phase 7c.3), so that what is laid out by
		// number (planet faces, belts, spaces) stays packed however many of the stars are only in the sky.
		int[] order = dev.outercraft.universe.Interstellar.order(list, toSpace, edge, room);
		reachable = order[0];
		List<StarSystem> numbered = new ArrayList<>(list.size());

		for (int k = 1; k < order.length; k++) {
			StarSystem s = list.get(order[k]);
			numbered.add(new StarSystem(k - 1, s.x(), s.y(), s.z(), s.kind(), s.temperature(), s.luminosity(), s.mass()));
		}

		systems = List.copyOf(numbered);
		Vector3d home = systems.getFirst().position(new Vector3d());
		dustScale = CORE_DEPTH / dustAlong(home, new Vector3d(home).negate().normalize(), home.length());
	}

	/**
	 * Whether a system is at least {@code apart} from every one in the grid (cells {@code apart} across), or is to be
	 * added anyway; if so, it is added.
	 */
	private static boolean clear(Map<Long, List<StarSystem>> grid, StarSystem system, double apart, boolean anyway) {
		long cx = (long) Math.floor(system.x() / apart), cy = (long) Math.floor(system.y() / apart), cz = (long) Math.floor(system.z() / apart);

		for (long dx = -1; dx <= 1; dx++) {
			for (long dy = -1; dy <= 1; dy++) {
				for (long dz = -1; dz <= 1; dz++) {
					for (StarSystem other : grid.getOrDefault(cell(cx + dx, cy + dy, cz + dz), List.of())) {
						double ex = other.x() - system.x(), ey = other.y() - system.y(), ez = other.z() - system.z();

						if (!anyway && ex * ex + ey * ey + ez * ez < apart * apart) {
							return false;
						}
					}
				}
			}
		}

		grid.computeIfAbsent(cell(cx, cy, cz), k -> new ArrayList<>(1)).add(system);

		return true;
	}

	private static long cell(long x, long y, long z) {
		return (x & 0x1FFFFF) << 42 | (y & 0x1FFFFF) << 21 | (z & 0x1FFFFF);
	}

	/** The galaxy for a home star's seed and a number of systems, laid out for 1x's systems ({@link #EDGE}). Cached; safe from any thread. */
	public static Galaxy of(long seed, int count) {
		return of(seed, count, EDGE);
	}

	/**
	 * The galaxy for a home star's seed and a number of systems, laid out for systems whose edges are so far from their
	 * stars (blocks): no two nearer than {@link #apartFor} that, numbered outward from home. Cached; safe from any thread.
	 */
	public static Galaxy of(long seed, int count, double edge) {
		return of(seed, count, edge, Integer.MAX_VALUE);
	}

	/** As {@link #of(long, int, double)}, with at most {@code room} systems that can be flown to, home's counted. */
	public static Galaxy of(long seed, int count, double edge, int room) {
		return CACHE.computeIfAbsent(new Key(seed, count, edge, room), k -> new Galaxy(k.seed(), k.count(), k.edge(), k.room()));
	}

	/**
	 * The galaxy with this seed in a world of this size and orbit size: as many systems can be flown to as fit between
	 * the stars and have room for their planets' and moons' spaces.
	 */
	public static Galaxy of(long seed, double scale, double orbits) {
		dev.outercraft.universe.PlotLayout.Geometry geometry = dev.outercraft.universe.PlotLayout.Geometry.of(scale, orbits);
		return of(seed, COUNT, geometry.spaceRadius(), (int) Math.min(Integer.MAX_VALUE, geometry.cubeSystems() + 1));
	}

	/** The galaxy a star system is in: the same for every system of a world (see {@link Universe#galaxySeed}). */
	public static Galaxy of(Universe universe) {
		return of(universe.galaxySeed(), universe.scale(), universe.orbits());
	}

	/** How far its systems' edges are from their stars, blocks. */
	public double edge() {
		return edge;
	}

	/** How many of its systems can be flown to: numbers 0 (home) up to this. */
	public int reachable() {
		return reachable;
	}

	/** How near one another its systems are at most, parsecs. */
	public double apart() {
		return apart;
	}

	/** The galaxy's seed, from the home star's (so it is not the star's). */
	public static long seedFor(long homeStarSeed) {
		return mix(homeStarSeed);
	}

	/**
	 * How many systems a world of this size has: {@link #COUNT} at every size (Phase 7c.3); how many of them can be flown
	 * to depends on the size ({@link #reachable}).
	 */
	public static int systemCount(double scale) {
		return COUNT;
	}

	/** {@link #systemCount(double)} for a world of this orbit size too: the same. */
	public static int systemCount(double scale, double orbits) {
		return COUNT;
	}

	public long seed() {
		return seed;
	}

	private volatile @Nullable List<String> names;

	/** Every system's star's name, by number: home's is Lantern (see {@link dev.outercraft.universe.SystemGenerator#starNames}). */
	public List<String> names() {
		List<String> known = names;

		if (known == null) {
			known = dev.outercraft.universe.SystemGenerator.starNames(seed, systems.size());
			names = known;
		}

		return known;
	}

	/** The name of a system's star. */
	public String name(int number) {
		return names().get(number);
	}

	/** The number of the system whose star has this name (any case), or -1. */
	public int byName(String name) {
		List<String> all = names();

		for (int i = 0; i < all.size(); i++) {
			if (all.get(i).equalsIgnoreCase(name)) {
				return i;
			}
		}

		return -1;
	}

	/** Every system, home first. */
	public List<StarSystem> systems() {
		return systems;
	}

	public StarSystem home() {
		return systems.getFirst();
	}

	/** Turns the galaxy's axes into space's. */
	public Matrix3dc toSpace() {
		return toSpace;
	}

	/** The galaxy's north (the disk's axis) in space's axes. */
	public Vector3d north(Vector3d into) {
		return toSpace.getColumn(1, into);
	}

	/**
	 * The galaxy's axes: north tilted {@link #INCLINATION} from the solar system's, toward a direction the
	 * seed picks, and turned about itself by the seed too (which sets where in the sky the core is).
	 */
	private static Matrix3d orientation(Random random) {
		Vector3d normal = new Vector3d(Ecliptic.NORMAL);
		Vector3d across = square(normal).rotateAxis(random.nextDouble() * 2 * Math.PI, normal.x, normal.y, normal.z);
		Vector3d north = new Vector3d(normal).mul(Math.cos(INCLINATION)).add(across.mul(Math.sin(INCLINATION))).normalize();
		Vector3d x = square(north).rotateAxis(random.nextDouble() * 2 * Math.PI, north.x, north.y, north.z);
		Vector3d z = new Vector3d(x).cross(north);
		return new Matrix3d(x, north, z);
	}

	/** Some unit vector square to a unit vector. */
	private static Vector3d square(Vector3dc v) {
		Vector3d a = Math.abs(v.x()) < 0.9 ? new Vector3d(1, 0, 0) : new Vector3d(0, 1, 0);
		return a.sub(new Vector3d(v).mul(a.dot(v))).normalize();
	}

	/** Places a system other than home, by where stars are: the bulge and bar, or the disk (more of it along the arms). */
	private StarSystem place(int index, Random random) {
		double x, y, z;
		boolean onArm = false;

		if (random.nextDouble() < BULGE_SHARE) {
			double along = random.nextGaussian() * BAR / Math.sqrt(2), across = random.nextGaussian() * 0.4 * BAR / Math.sqrt(2);
			y = random.nextGaussian() * 0.3 * BAR / Math.sqrt(2);
			x = along * Math.cos(barAngle) - across * Math.sin(barAngle);
			z = along * Math.sin(barAngle) + across * Math.cos(barAngle);
			Kind kind = pick(random, false, true);
			return make(index, x, y, z, kind, random);
		}

		double r;

		do {
			r = -DISK_SCALE * Math.log(random.nextDouble() * random.nextDouble() + 1e-300);
		} while (r > RADIUS || r < 0.05 * RADIUS);

		double theta;

		if (r > BAR && random.nextDouble() < ARM_SHARE) {
			int arm = pickArm(random);
			theta = armAngle(arm, r) + random.nextGaussian() * ARM_WIDTH / r;
			onArm = true;
		} else {
			theta = random.nextDouble() * 2 * Math.PI;
		}

		double u = random.nextDouble();
		y = (random.nextBoolean() ? 1 : -1) * THICKNESS * -Math.log(1 - u);
		x = r * Math.cos(theta);
		z = r * Math.sin(theta);
		return make(index, x, y, z, pick(random, onArm, false), random);
	}

	/**
	 * Places one of home's neighbors: anywhere across the disk within {@link #NEIGHBORHOOD} of it, and above
	 * and below the disk's middle as its stars are; young stars too where that is along an arm.
	 */
	private StarSystem neighbor(int index, StarSystem home, Random random) {
		double x, y, z;

		do {
			double r = NEIGHBORHOOD * Math.sqrt(random.nextDouble()), theta = random.nextDouble() * 2 * Math.PI;
			x = home.x() + r * Math.cos(theta);
			z = home.z() + r * Math.sin(theta);
			y = (random.nextBoolean() ? 1 : -1) * THICKNESS * -Math.log(1 - random.nextDouble());
		} while (Math.abs(y) > 3 * THICKNESS || (x - home.x()) * (x - home.x()) + (y - home.y()) * (y - home.y()) + (z - home.z()) * (z - home.z()) < 1);

		return make(index, x, y, z, pick(random, armFactor(x, z) > 0.5, false), random);
	}

	private static Kind pick(Random random, boolean onArm, boolean bulge) {
		double total = 0;

		for (Kind kind : Kind.values()) {
			total += share(kind, onArm, bulge);
		}

		double at = random.nextDouble() * total;

		for (Kind kind : Kind.values()) {
			at -= share(kind, onArm, bulge);

			if (at < 0) {
				return kind;
			}
		}

		return Kind.RED_DWARF;
	}

	/** How common a kind is in a place: young stars only along the arms (where they are three times as common as on average). */
	private static double share(Kind kind, boolean onArm, boolean bulge) {
		if (bulge) {
			return kind.bulgeShare;
		}

		return kind.young() ? onArm ? kind.diskShare / ARM_SHARE : 0 : kind.diskShare;
	}

	private static StarSystem make(int index, double x, double y, double z, Kind kind, Random random) {
		double f = random.nextDouble();
		double temperature = kind.coolest + (kind.hottest - kind.coolest) * f;
		double luminosity = Math.exp(Math.log(kind.faintest) + (Math.log(kind.brightest) - Math.log(kind.faintest)) * f);
		double mass = kind.lightest + (kind.heaviest - kind.lightest) * f;
		return new StarSystem(index, x, y, z, kind, temperature, luminosity, mass);
	}

	private static int pickArm(Random random) {
		double total = 0;

		for (double s : ARM_STRENGTH) {
			total += s;
		}

		double at = random.nextDouble() * total;

		for (int k = 0; k < ARM_STRENGTH.length; k++) {
			at -= ARM_STRENGTH[k];

			if (at < 0) {
				return k;
			}
		}

		return 0;
	}

	/** The angle round the center at which an arm passes a distance from it (a logarithmic spiral from the bar's end). */
	double armAngle(int arm, double r) {
		return armPhase[arm] + Math.log(Math.max(r, BAR) / BAR) / Math.tan(PITCH);
	}

	/** How much a place in the disk is on an arm: 1 in the middle of a strong one, falling off across it. */
	double armFactor(double x, double z) {
		double r = Math.sqrt(x * x + z * z);

		if (r < 0.7 * BAR) {
			return 0;
		}

		double theta = Math.atan2(z, x), f = 0;

		for (int k = 0; k < armPhase.length; k++) {
			double d = theta - armAngle(k, r);
			d -= 2 * Math.PI * Math.floor(d / (2 * Math.PI) + 0.5);
			double across = d * r / ARM_WIDTH;
			f += ARM_STRENGTH[k] * Math.exp(-0.5 * across * across);
		}

		return Math.min(f, 1) * Math.min(1, (r - 0.7 * BAR) / (0.3 * BAR));
	}

	/** How dense the disk's light is at a place (1 at the center of the disk's plane, without the arms). */
	double diskLight(double x, double y, double z, double arm) {
		double r = Math.sqrt(x * x + z * z);
		double edge = r > RADIUS ? Math.exp(-(r - RADIUS) / (0.05 * RADIUS)) : 1;
		return Math.exp(-r / DISK_SCALE - Math.abs(y) / THICKNESS) * (0.3 + 0.7 * arm) * edge;
	}

	/** How dense the bulge and bar's light is at a place. */
	double bulgeLight(double x, double y, double z) {
		double along = x * Math.cos(barAngle) + z * Math.sin(barAngle), across = -x * Math.sin(barAngle) + z * Math.cos(barAngle);
		double a = along / BAR, b = across / (0.4 * BAR), c = y / (0.3 * BAR);
		return 2.2 * Math.exp(-(a * a + b * b + c * c));
	}

	/** How dense the dust is at a place: in a thin layer along the arms, thinning out toward the center (cleared by the bulge). */
	double dust(double x, double y, double z, double arm) {
		double r = Math.sqrt(x * x + z * z);
		double inner = Math.min(1, r / (0.5 * BAR));
		double edge = r > RADIUS ? Math.exp(-(r - RADIUS) / (0.05 * RADIUS)) : 1;
		return Math.exp(-r / (1.4 * DISK_SCALE) - Math.abs(y) / DUST_THICKNESS) * (0.2 + 0.8 * arm) * inner * edge;
	}

	/** How far a line of sight is followed: across the whole galaxy, from anywhere in it. */
	private static final double REACH = 2.3 * RADIUS;

	/** The dust along a line, as a sum of density times length (parsecs). */
	private double dustAlong(Vector3dc from, Vector3dc dir, double length) {
		int steps = 200;
		double sum = 0, before = 0;

		for (int i = 1; i <= steps; i++) {
			double f = (double) i / steps, t = length * f * f, mid = 0.5 * (before + t);
			double x = from.x() + dir.x() * mid, y = from.y() + dir.y() * mid, z = from.z() + dir.z() * mid;
			sum += dust(x, y, z, armFactor(x, z)) * (t - before);
			before = t;
		}

		return sum;
	}

	/**
	 * How far the observer goes (parsecs) before the dust in front of every star is worked out again; in between, it is
	 * worked out fresh for stars nearer than {@code DEPTHS_FRESH_WITHIN}, or {@code DEPTHS_FRESH_PER_MOVED} times as far
	 * as the observer has come, where a move changes the line of sight more than next to nothing.
	 */
	private static final double DEPTHS_KEPT = 0.5, DEPTHS_FRESH_WITHIN = 20, DEPTHS_FRESH_PER_MOVED = 100;
	private @Nullable Vector3d depthsFrom;
	private double @Nullable [] depths;
	/** Whether the dust in front of every star is being worked out again, in the background. */
	private boolean depthsComing;
	/** Where every star's dust is worked out again: one thread of low priority, so as not to hold up the game. */
	private static final java.util.concurrent.ExecutorService DEPTHS = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
		Thread thread = new Thread(r, "OuterCraft galaxy dust");
		thread.setDaemon(true);
		thread.setPriority(Thread.MIN_PRIORITY);
		return thread;
	});

	/**
	 * The dust's optical depth in front of each star from about here (Phase 7c.3: with 48,000 stars, working it out every
	 * time the sky is took most of a second, and the sky fell behind at speed). The first time, here and now; after that,
	 * once the observer has gone {@link #DEPTHS_KEPT}, again from there in the background, these kept meanwhile (and the
	 * nearer stars worked out fresh, see {@link #skyFrom(Vector3dc, double)}). Called holding this galaxy's lock.
	 */
	private double[] depthsFrom(Vector3dc observer) {
		if (depths == null || depthsFrom == null) {
			depths = depthsAt(observer);
			depthsFrom = new Vector3d(observer);
		} else if (!depthsComing && depthsFrom.distance(observer) > DEPTHS_KEPT) {
			depthsComing = true;
			Vector3d at = new Vector3d(observer);
			DEPTHS.execute(() -> {
				double[] made = depthsAt(at);

				synchronized (this) {
					depths = made;
					depthsFrom = at;
					depthsComing = false;
				}
			});
		}

		return depths;
	}

	private double[] depthsAt(Vector3dc observer) {
		double[] made = new double[systems.size()];

		for (StarSystem system : systems) {
			Vector3d dir = system.position(new Vector3d()).sub(observer);
			double distance = dir.length();
			made[system.index()] = distance < DEPTHS_FRESH_WITHIN ? 0 : dustScale * dustAlong(observer, dir.div(distance), distance);
		}

		return made;
	}

	/** Every system other than one at the observer, as seen from there: dimmed by distance and by the dust in between. */
	public List<SkyStar> skyFrom(Vector3dc observer) {
		return skyFrom(observer, 1);
	}

	/** {@link #skyFrom(Vector3dc)}, leaving out stars nearer than {@code nearest} parsecs (in a system, its own star; out between the stars, next to none). */
	public List<SkyStar> skyFrom(Vector3dc observer, double nearest) {
		List<SkyStar> sky = new ArrayList<>(systems.size());
		double[] depths;
		double fresh;

		synchronized (this) {
			depths = depthsFrom(observer);
			fresh = Math.max(DEPTHS_FRESH_WITHIN, DEPTHS_FRESH_PER_MOVED * depthsFrom.distance(observer));
		}

		for (StarSystem system : systems) {
			Vector3d dir = system.position(new Vector3d()).sub(observer);
			double distance = dir.length();

			if (distance < nearest) {
				continue;
			}

			dir.div(distance);
			double depth = distance < fresh ? dustScale * dustAlong(observer, dir, distance) : depths[system.index()];
			sky.add(new SkyStar(system, dir, distance, system.luminosity() / (distance * distance) * Math.exp(-depth)));
		}

		return sky;
	}

	/** Colors of the galaxy's light: the old stars of the bulge, the disk's between the arms, and the arms' young stars. */
	private static final double[] BULGE_COLOR = {1.0, 0.8, 0.58}, DISK_COLOR = {1.0, 0.9, 0.78}, ARM_COLOR = {0.75, 0.85, 1.0};
	/** How much more the dust dims red, green and blue (blue most: dust reddens what is behind it). */
	private static final double[] REDDENING = {0.75, 1.0, 1.3};

	/**
	 * The unresolved light of the galaxy's stars along a line of sight from the observer (the Milky Way's band
	 * and its core), red, green and blue, in units of the disk's light density times parsecs: all the
	 * galaxy's stars, not just the catalog's, behind dust.
	 */
	public double[] glow(Vector3dc observer, Vector3dc dir, int steps) {
		double[] light = new double[3];
		double depth = 0, before = 0;

		for (int i = 1; i <= steps; i++) {
			double f = (double) i / steps, t = REACH * f * f, mid = 0.5 * (before + t), ds = t - before;
			double x = observer.x() + dir.x() * mid, y = observer.y() + dir.y() * mid, z = observer.z() + dir.z() * mid;
			double arm = armFactor(x, z);
			double disk = diskLight(x, y, z, arm), bulge = bulgeLight(x, y, z);
			double dustHere = dust(x, y, z, arm) * dustScale * ds;

			for (int c = 0; c < 3; c++) {
				double color = bulge * BULGE_COLOR[c] + disk * (DISK_COLOR[c] + (ARM_COLOR[c] - DISK_COLOR[c]) * arm);
				light[c] += color * Math.exp(-(depth + 0.5 * dustHere) * REDDENING[c]) * ds;
			}

			depth += dustHere;
			before = t;
		}

		return light;
	}

	/** A seed of the galaxy's own from the home star's (so it is not the star's). */
	private static long mix(long seed) {
		long z = seed ^ 0x6A09E667F3BCC909L;
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}
}
