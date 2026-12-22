package dev.outercraft.galaxy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.joml.Matrix3d;
import org.joml.Matrix3dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.universe.Ecliptic;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;

/**
 * The galaxy round the solar system (Phase 7a, asked for on 2026-11-21): a catalog of star systems worked out
 * from the world, a barred spiral disk round a black hole at its center, with home partway out along an arm.
 * Every star drawn in the night sky is one of these systems (7b on makes them real places to go).
 *
 * <p>Positions are in parsecs in the galaxy's own axes, from its center: the disk lies in x and z, with y
 * its north. {@link #toSpace()} turns those axes into space's (the world's, which the solar system's orbits are
 * worked out in): the disk lies flat in the world (Phase 7c.4), so it is tilted against the solar system's plane
 * ({@link Ecliptic#NORMAL}) by {@link #INCLINATION}, about as the real Milky Way is against ours.
 *
 * <p>Since Phase 7c.4 the whole galaxy is the whole world ({@link dev.outercraft.universe.Interstellar}), and every
 * star in it is a system that can be flown to, packed as close as their spheres allow ({@link #fill}).
 *
 * <p>The same galaxy comes from the same world on the server and on every client: it is worked out from the
 * home star's own seed (sent to clients, unlike the world seed) and the world's size, which sets how many
 * systems fit (bigger worlds' systems take more room, so fewer do).
 */
public final class Galaxy {
	/**
	 * How far home's disk reaches from the center, in parsecs (every galaxy's world is laid out for this, and a galaxy
	 * of another size has as many more blocks to a parsec as it is smaller: {@link GalaxyShape}).
	 */
	public static final double RADIUS = 15_000;
	/** How much the dust dims the core seen from home, along the plane (in optical depths: e to the minus this). */
	static final double CORE_DEPTH = 3.2;
	/**
	 * The angle between the galaxy's plane and the solar system's (the real Milky Way's is about 60 degrees): the disk
	 * lies flat in the world and the solar system's plane is square to (1, 1, 1), so 54.7 degrees.
	 */
	static final double INCLINATION = Math.acos(1 / Math.sqrt(3));
	/** Of the disk's young stars, how many keep to its arms. */
	static final double ARM_SHARE = 0.6;
	/**
	 * How many systems a galaxy has at most (chosen on 2026-12-15 with the packed galaxy): as many as fit, packed, up to
	 * this. Worlds up to 3x have about this many; bigger worlds' systems are bigger, and fewer fit.
	 */
	public static final int TARGET = 150_000;
	/** How much room (blocks) is left between two systems' spheres at least, besides their spheres. */
	public static final double GAP = 48_000;
	/** How far round the black hole (blocks) no system's sphere comes. */
	public static final double HOLE_CLEARING = 1_000_000;
	/**
	 * How many systems a cube of the space between them (each {@link #apart} across) holds, packed: measured, filling
	 * until 3,000 in a row find no room. Used to guess how thick a slab the systems wanted fill.
	 */
	private static final double PACKED = 0.62;
	/** How many tries in a row may find no room before the slab is made thicker, or the filling ends. */
	private static final int TRIES = 3000;

	/** The smallest systems' edge, 1x's: what a galaxy is laid out for when no world's size is given. */
	public static final double EDGE = 120_000;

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

	private record Key(long seed, double edge, double perParsec, int target, GalaxyShape shape) {
	}

	private static final Map<Key, Galaxy> CACHE = new ConcurrentHashMap<>();

	private final long seed;
	/** What it is like: its kind, size, disk, arms and stars (since Phase 7f; home's is {@link GalaxyShape#HOME}). */
	private final GalaxyShape shape;
	private final double barAngle;
	private final double[] armPhase;
	/** How far a line of sight is followed (across the whole galaxy, from anywhere in it), and how far out the dust is mapped and how finely. */
	private final double reach, dustOut, dustCell;
	private final List<StarSystem> systems;
	private final Matrix3d toSpace;
	/** Dust's optical depth per parsec at a dust density of 1. */
	private final double dustScale;

	/** How near one another systems are at most, parsecs. */
	private final double apart;
	/** How far its systems' edges are from their stars, in blocks (their spheres between the stars). */
	private final double edge;
	/** Blocks to a parsec between the stars. */
	private final double perParsec;
	/** How far above and below the disk's middle its systems are (parsecs), at most. */
	private final double thickness;

	private Galaxy(long seed, double edge, double perParsec, int target, GalaxyShape shape) {
		this.shape = shape;
		this.apart = (2 * edge + GAP) / perParsec;
		this.edge = edge;
		this.perParsec = perParsec;
		this.seed = seed;
		reach = 2.3 * shape.radius();
		dustOut = 1.4 * shape.radius();
		dustCell = 40 * shape.radius() / RADIUS;
		Random random = new Random(seed);
		barAngle = random.nextDouble() * Math.PI;
		armPhase = new double[shape.arms().length];

		for (int k = 0; k < armPhase.length; k++) {
			armPhase[k] = barAngle + k * 2 * Math.PI / armPhase.length;
		}

		toSpace = orientation(random);
		StarSystem home = first(shape);
		Fill fill = fill(home, target, random);
		thickness = fill.thickness();
		List<StarSystem> list = fill.systems();

		// Numbered outward from home.
		Integer[] byDistance = new Integer[list.size() - 1];
		double[] distance = new double[list.size()];

		for (int i = 1; i < list.size(); i++) {
			StarSystem s = list.get(i);
			distance[i] = (s.x() - home.x()) * (s.x() - home.x()) + (s.y() - home.y()) * (s.y() - home.y()) + (s.z() - home.z()) * (s.z() - home.z());
			byDistance[i - 1] = i;
		}

		Arrays.sort(byDistance, (a, b) -> Double.compare(distance[a], distance[b]));
		List<StarSystem> numbered = new ArrayList<>(list.size());
		numbered.add(home);

		for (int i : byDistance) {
			StarSystem s = list.get(i);
			numbered.add(new StarSystem(numbered.size(), s.x(), s.y(), s.z(), s.kind(), s.temperature(), s.luminosity(), s.mass()));
		}

		systems = List.copyOf(numbered);
		Vector3d at = home.position(new Vector3d());
		// Home's core is dimmed by CORE_DEPTH seen from home; another galaxy's from its arrival by as much more or less as it is dustier.
		double along = dustAlong(at, new Vector3d(at).negate().normalize(), at.length());
		dustScale = along > 0 ? CORE_DEPTH * shape.dustiness() / along : 0;
	}

	/**
	 * System 0, a sun: home's partway out along a strong arm, a little above the middle of the disk; in another galaxy,
	 * its arrival (Phase 7f) as far out as its shape says, in the middle plane, in a spiral's on an arm, in an irregular's
	 * biggest lump.
	 */
	private StarSystem first(GalaxyShape shape) {
		double r = shape.arrival() * shape.radius(), x, z;

		if (shape.type().spiral()) {
			double theta = armAngle(0, r) + 0.6 * shape.armWidth() / r;
			x = r * Math.cos(theta);
			z = r * Math.sin(theta);
		} else if (shape.type() == GalaxyShape.Type.IRREGULAR) {
			double[] lump = shape.biggestClump();
			x = lump[0];
			z = lump[1];
		} else {
			x = r * Math.cos(barAngle);
			z = r * Math.sin(barAngle);
		}

		return new StarSystem(0, x, 0.0015 * shape.radius(), z, Kind.YELLOW_DWARF, 5772, 1, 1);
	}

	private record Fill(List<StarSystem> systems, double thickness) {
	}

	/**
	 * Every system, home first (Phase 7c.4, asked for on 2026-12-15: "make the entire galaxy reachable and filled with
	 * stars"): packed as close as their spheres allow, {@link #apart} at least, anywhere across the disk out to
	 * {@link #RADIUS} and clear of the black hole, and in a slab about its middle as thick as is needed for {@code target}
	 * of them, up to as thick as the world allows ({@link dev.outercraft.universe.Interstellar#TOP}). Each place is drawn
	 * evenly, and kept if it is far enough from every one kept before; when many in a row are not, the slab is made
	 * thicker, until it is as thick as it can be. Each star's kind is by where it is: the bulge's old stars where its light
	 * is more than the disk's, young ones only along the arms.
	 */
	private Fill fill(StarSystem home, int target, Random random) {
		double radius = shape.radius();
		double hole = (HOLE_CLEARING + edge) / perParsec, most = Math.max(apart, (Interstellar.TOP - edge) / perParsec);
		double area = Math.PI * (radius * radius - hole * hole);
		// A first guess at the slab: as thick as the systems wanted fill, packed (an elliptical's as thick as it is, or as the world allows).
		double slab = shape.type() == GalaxyShape.Type.ELLIPTICAL ? Math.clamp(shape.flattening() * radius, apart, most)
				: Math.clamp(target / (PACKED / (apart * apart * apart) * area) / 2, apart, most);
		int across = (int) Math.ceil(2 * radius / apart) + 3, up = (int) Math.ceil(2 * most / apart) + 3;
		// The systems by cell of a grid apart across: each cell's first, and each system's next in its cell.
		int[] first = new int[across * across * up];
		Arrays.fill(first, -1);
		int[] next = new int[Math.max(16, target)];
		double[] xs = new double[next.length], ys = new double[next.length], zs = new double[next.length];
		List<StarSystem> list = new ArrayList<>();
		int count = 0, misses = 0;
		double x = home.x(), y = home.y(), z = home.z();

		while (count < target) {
			if (count > 0) {
				double r = radius * Math.sqrt(random.nextDouble()), theta = random.nextDouble() * 2 * Math.PI;
				x = r * Math.cos(theta);
				y = (2 * random.nextDouble() - 1) * slab;
				z = r * Math.sin(theta);
			}

			int cx = (int) Math.floor((x + radius) / apart) + 1, cy = (int) Math.floor((y + most) / apart) + 1, cz = (int) Math.floor((z + radius) / apart) + 1;
			boolean clear = count == 0 || x * x + y * y + z * z > hole * hole && within(x, y, z, slab);

			for (int dy = -1; dy <= 1 && clear; dy++) {
				for (int dz = -1; dz <= 1 && clear; dz++) {
					for (int dx = -1; dx <= 1 && clear; dx++) {
						for (int i = first[((cy + dy) * across + cz + dz) * across + cx + dx]; i >= 0; i = next[i]) {
							double ex = xs[i] - x, ey = ys[i] - y, ez = zs[i] - z;

							if (ex * ex + ey * ey + ez * ez < apart * apart) {
								clear = false;
								break;
							}
						}
					}
				}
			}

			if (!clear) {
				if (++misses >= TRIES) {
					if (slab >= most) {
						break;
					}

					slab = Math.min(most, slab * 1.15);
					misses = 0;
				}

				continue;
			}

			int cell = (cy * across + cz) * across + cx;
			xs[count] = x;
			ys[count] = y;
			zs[count] = z;
			next[count] = first[cell];
			first[cell] = count;
			list.add(count == 0 ? home : make(count, x, y, z, kindAt(x, y, z, random), random));
			count++;
			misses = 0;
		}

		double thickest = 0;

		for (int i = 0; i < count; i++) {
			thickest = Math.max(thickest, Math.abs(ys[i]));
		}

		return new Fill(list, thickest);
	}

	/**
	 * Whether a place may hold a system, besides being in the disk's circle: anywhere in a spiral's slab; within an
	 * elliptical's ellipsoid (its height as much of the slab as it may be); in an irregular's lumps.
	 */
	private boolean within(double x, double y, double z, double slab) {
		return switch (shape.type()) {
			case BARRED_SPIRAL, SPIRAL -> true;
			case ELLIPTICAL -> {
				double r = shape.radius(), h = Math.min(slab, shape.flattening() * r);
				yield (x * x + z * z) / (r * r) + y * y / (h * h) <= 1;
			}
			case IRREGULAR -> shape.clumping(x, z) > 0.15;
		};
	}

	/** A star's kind for where it is: the bulge's old stars where its light is more than the disk's; young stars only along the arms (an irregular's lumps). */
	private Kind kindAt(double x, double y, double z, Random random) {
		double arm = armFactor(x, z);
		boolean bulge = bulgeLight(x, y, z) > diskLight(x, y, z, arm);
		return pick(random, !bulge && arm > 0.5, bulge, shape.youngness());
	}

	/**
	 * A galaxy for a home star's seed laid out for 1x's systems, with this many systems at most (for tests and tools).
	 * Cached; safe from any thread.
	 */
	public static Galaxy of(long seed, int target) {
		return of(seed, EDGE, PlotLayout.Geometry.of(1).blocksPerParsec(), target);
	}

	/**
	 * The galaxy for a home star's seed, for systems whose edges are so far from their stars (blocks), so many blocks to a
	 * parsec between the stars, and with this many systems at most. Cached; safe from any thread.
	 */
	public static Galaxy of(long seed, double edge, double perParsec, int target) {
		return of(seed, edge, perParsec, target, GalaxyShape.HOME);
	}

	/** {@link #of(long, double, double, int)} for a galaxy of this shape. */
	public static Galaxy of(long seed, double edge, double perParsec, int target, GalaxyShape shape) {
		return CACHE.computeIfAbsent(new Key(seed, edge, perParsec, target, shape), k -> new Galaxy(k.seed(), k.edge(), k.perParsec(), k.target(), k.shape()));
	}

	/**
	 * The galaxy with this seed in a world of this size and orbit size: as many systems as fit, packed, up to
	 * {@link #TARGET}, and as many as the world has room for the blocks and spaces of.
	 */
	public static Galaxy of(long seed, double scale, double orbits) {
		return of(seed, scale, orbits, GalaxyShape.HOME);
	}

	/**
	 * {@link #of(long, double, double)} for a galaxy of this shape (Phase 7f): filling its world as home's does, so with
	 * as many more blocks to a parsec as it is smaller, and as many systems as its shape has at most.
	 */
	public static Galaxy of(long seed, double scale, double orbits, GalaxyShape shape) {
		PlotLayout.Geometry geometry = PlotLayout.Geometry.of(scale, orbits);
		return of(seed, geometry.spaceRadius(), geometry.blocksPerParsec() * RADIUS / shape.radius(), Math.min(shape.target(), geometry.systemRoom()), shape);
	}

	/** What it is like: its kind, size, arms and stars. */
	public GalaxyShape shape() {
		return shape;
	}

	/** How far its stars reach from its center, parsecs. */
	public double radius() {
		return shape.radius();
	}

	/** The galaxy a star system is in: the same for every system of a world (see {@link Universe#galaxySeed}). */
	public static Galaxy of(Universe universe) {
		return of(universe.galaxySeed(), universe.scale(), universe.orbits(), universe.shape());
	}

	/** How far its systems' edges are from their stars, blocks. */
	public double edge() {
		return edge;
	}

	/** How many of its systems can be flown to: every one, numbers 0 (home) up to this. */
	public int reachable() {
		return systems.size();
	}

	/** Blocks to a parsec between the stars. */
	public double blocksPerParsec() {
		return perParsec;
	}

	/** How far above and below the disk's middle its systems are, at most (parsecs). */
	public double thickness() {
		return thickness;
	}

	/** How near one another its systems are at most, parsecs. */
	public double apart() {
		return apart;
	}

	/** The galaxy's seed, from the home star's (so it is not the star's). */
	public static long seedFor(long homeStarSeed) {
		return mix(homeStarSeed);
	}

	public long seed() {
		return seed;
	}

	private volatile @Nullable List<String> names;

	/** Every system's star's name, by number: home's is Lantern (see {@link dev.outercraft.universe.SystemGenerator#starNames}). */
	public List<String> names() {
		List<String> known = names;

		if (known == null) {
			known = SystemGenerator.starNames(seed, systems.size());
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

	/** How thick its stars are where one arrives in it (its home's place), for {@link #starsAround}; worked out when first asked. */
	private double homeStars = Double.NaN;

	/**
	 * How thick its stars are at a place (parsecs, its axes), against where one arrives in it (1): the disk's and the
	 * bulge's light, as its glow has them, so a few times more toward its core and along its arms, less between them, far
	 * less out past its rim, and none far off. Far too many to be in the catalog, they are its sky's faint stars all round
	 * (2026-12-20, see {@code GalaxySky.fieldStars}).
	 */
	public double starsAround(Vector3dc place) {
		if (Double.isNaN(homeStars)) {
			Vector3d home = home().position(new Vector3d());
			homeStars = Math.max(1e-9, starLight(home.x, home.y, home.z));
		}

		return starLight(place.x(), place.y(), place.z()) / homeStars;
	}

	private double starLight(double x, double y, double z) {
		return diskLight(x, y, z, armFactor(x, z)) + bulgeLight(x, y, z);
	}

	/** Turns the galaxy's axes into space's. */
	public Matrix3dc toSpace() {
		return toSpace;
	}

	/** The galaxy's north (the disk's axis) in space's axes. */
	public Vector3d north(Vector3d into) {
		return toSpace.getColumn(1, into);
	}

	/** The galaxy's axes: north the world's up (its disk flat in the world), turned about it by the seed (which sets where in the sky the core is). */
	private static Matrix3d orientation(Random random) {
		double turn = random.nextDouble() * 2 * Math.PI;
		Vector3d north = new Vector3d(0, 1, 0), x = new Vector3d(Math.cos(turn), 0, Math.sin(turn));
		Vector3d z = new Vector3d(x).cross(north);
		return new Matrix3d(x, north, z);
	}

	private static Kind pick(Random random, boolean onArm, boolean bulge, double youngness) {
		double total = 0;

		for (Kind kind : Kind.values()) {
			total += share(kind, onArm, bulge, youngness);
		}

		double at = random.nextDouble() * total;

		for (Kind kind : Kind.values()) {
			at -= share(kind, onArm, bulge, youngness);

			if (at < 0) {
				return kind;
			}
		}

		return Kind.RED_DWARF;
	}

	/** How common a kind is in a place: young stars only along the arms (where they are three times as common as on average). */
	private static double share(Kind kind, boolean onArm, boolean bulge, double youngness) {
		if (bulge) {
			return kind.bulgeShare;
		}

		return kind.young() ? onArm ? kind.diskShare / ARM_SHARE * youngness : 0 : kind.diskShare;
	}

	private static StarSystem make(int index, double x, double y, double z, Kind kind, Random random) {
		double f = random.nextDouble();
		double temperature = kind.coolest + (kind.hottest - kind.coolest) * f;
		double luminosity = Math.exp(Math.log(kind.faintest) + (Math.log(kind.brightest) - Math.log(kind.faintest)) * f);
		double mass = kind.lightest + (kind.heaviest - kind.lightest) * f;
		return new StarSystem(index, x, y, z, kind, temperature, luminosity, mass);
	}

	/** The angle round the center at which an arm passes a distance from it (a logarithmic spiral from the bar's end). */
	double armAngle(int arm, double r) {
		double bar = shape.bar();
		return armPhase[arm] + Math.log(Math.max(r, bar) / bar) / Math.tan(shape.pitch());
	}

	/**
	 * How much a place in the disk is on an arm: 1 in the middle of a strong one, falling off across it. An irregular's
	 * lumps are its arms (where its young stars are); an elliptical has none.
	 */
	double armFactor(double x, double z) {
		if (shape.type() == GalaxyShape.Type.IRREGULAR) {
			return Math.min(1, shape.clumping(x, z));
		}

		double r = Math.sqrt(x * x + z * z), bar = shape.bar();

		if (armPhase.length == 0 || r < 0.7 * bar) {
			return 0;
		}

		double theta = Math.atan2(z, x), f = 0;
		double[] strength = shape.arms();

		for (int k = 0; k < armPhase.length; k++) {
			double d = theta - armAngle(k, r);
			d -= 2 * Math.PI * Math.floor(d / (2 * Math.PI) + 0.5);
			double across = d * r / shape.armWidth();
			f += strength[k] * Math.exp(-0.5 * across * across);
		}

		return Math.min(f, 1) * Math.min(1, (r - 0.7 * bar) / (0.3 * bar));
	}

	/** How far past its edge its light fades, at 1/e. */
	private double edgeFade(double r) {
		double radius = shape.radius();
		return r > radius ? Math.exp(-(r - radius) / (0.05 * radius)) : 1;
	}

	/** How dense the disk's light is at a place (1 at the center of the disk's plane, without the arms; none in an elliptical). */
	double diskLight(double x, double y, double z, double arm) {
		if (shape.type() == GalaxyShape.Type.ELLIPTICAL) {
			return 0;
		}

		double r = Math.sqrt(x * x + z * z);
		double lumps = shape.type() == GalaxyShape.Type.IRREGULAR ? 0.2 + shape.clumping(x, z) : 1;
		return Math.exp(-r / shape.diskScale() - Math.abs(y) / shape.thickness()) * (0.3 + 0.7 * arm) * edgeFade(r) * lumps;
	}

	/** How dense the bulge and bar's light is at a place (a barred spiral's bar; another spiral's round bulge; all of an elliptical). */
	double bulgeLight(double x, double y, double z) {
		double bar = shape.bar();

		return switch (shape.type()) {
			case BARRED_SPIRAL -> {
				double along = x * Math.cos(barAngle) + z * Math.sin(barAngle), across = -x * Math.sin(barAngle) + z * Math.cos(barAngle);
				double a = along / bar, b = across / (0.4 * bar), c = y / (0.3 * bar);
				yield 2.2 * Math.exp(-(a * a + b * b + c * c));
			}
			case SPIRAL -> {
				double a = x / (0.6 * bar), b = z / (0.6 * bar), c = y / (0.4 * bar);
				yield 2.2 * Math.exp(-(a * a + b * b + c * c));
			}
			case ELLIPTICAL -> {
				// As an elliptical's light falls off (de Vaucouleurs' law, near enough), over an ellipsoid so flattened.
				double h = shape.flattening() * shape.radius();
				double m = Math.sqrt((x * x + z * z) / (bar * bar) + y * y / (h * h * bar * bar / (shape.radius() * shape.radius())));
				yield 6 * Math.exp(-3 * Math.sqrt(m)) * edgeFade(Math.sqrt(x * x + z * z + y * y / (shape.flattening() * shape.flattening())));
			}
			case IRREGULAR -> 0;
		};
	}

	/** How dense the dust is at a place: in a thin layer along the arms, thinning out toward the center (cleared by the bulge). */
	double dust(double x, double y, double z, double arm) {
		double r = Math.sqrt(x * x + z * z);
		double inner = shape.type() == GalaxyShape.Type.IRREGULAR ? 1 : Math.min(1, r / (0.5 * shape.bar()));
		return shape.dustiness() * Math.exp(-r / (1.4 * shape.diskScale()) - Math.abs(y) / shape.dustThickness()) * (0.2 + 0.8 * arm) * inner * edgeFade(r);
	}
	/** The dust in the disk's middle plane, by cell {@link #DUST_CELL} across: worked out once, the first time it is needed. */
	private volatile float @Nullable [] dustMap;

	/**
	 * {@link #dust} as near as makes no difference, looked up (Phase 7c.4: 150,000 stars' lines of sight are too many to
	 * work out the arms for every step of): it is the middle plane's, from a map of it, thinning out above and below.
	 */
	private double dustQuickly(double x, double y, double z) {
		float[] map = dustMap;
		int n = (int) Math.ceil(2 * dustOut / dustCell) + 1;

		if (map == null) {
			map = new float[n * n];

			for (int j = 0; j < n; j++) {
				for (int i = 0; i < n; i++) {
					double px = -dustOut + i * dustCell, pz = -dustOut + j * dustCell;
					map[j * n + i] = (float) dust(px, 0, pz, armFactor(px, pz));
				}
			}

			dustMap = map;
		}

		double fx = (x + dustOut) / dustCell, fz = (z + dustOut) / dustCell;
		int i = (int) Math.floor(fx), j = (int) Math.floor(fz);

		if (i < 0 || j < 0 || i >= n - 1 || j >= n - 1) {
			return 0;
		}

		double u = fx - i, v = fz - j;
		double plane = (map[j * n + i] * (1 - u) + map[j * n + i + 1] * u) * (1 - v) + (map[(j + 1) * n + i] * (1 - u) + map[(j + 1) * n + i + 1] * u) * v;
		return plane * Math.exp(-Math.abs(y) / shape.dustThickness());
	}

	/** The dust along a line, as a sum of density times length (parsecs). */
	private double dustAlong(Vector3dc from, Vector3dc dir, double length) {
		int steps = 200;
		double sum = 0, before = 0;

		for (int i = 1; i <= steps; i++) {
			double f = (double) i / steps, t = length * f * f, mid = 0.5 * (before + t);
			double x = from.x() + dir.x() * mid, y = from.y() + dir.y() * mid, z = from.z() + dir.z() * mid;
			sum += dustQuickly(x, y, z) * (t - before);
			before = t;
		}

		return sum;
	}

	/**
	 * How far the observer goes (parsecs) before the dust in front of every star is worked out again; in between, it is
	 * worked out fresh for stars nearer than {@code DEPTHS_FRESH_WITHIN}, or {@code DEPTHS_FRESH_PER_MOVED} times as far
	 * as the observer has come, where a move changes the line of sight more than next to nothing.
	 */
	private static final double DEPTHS_KEPT = 5, DEPTHS_FRESH_WITHIN = 20, DEPTHS_FRESH_PER_MOVED = 100;
	private @Nullable Vector3d depthsFrom;
	private double @Nullable [] depths;
	/** Whether the dust in front of every star is being worked out again, in the background. */
	private boolean depthsComing;
	/** Where every star's dust is worked out again: one thread of low priority, so as not to hold up the game. */
	private static final ExecutorService DEPTHS = Executors.newSingleThreadExecutor(r -> {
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
			double f = (double) i / steps, t = reach * f * f, mid = 0.5 * (before + t), ds = t - before;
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

	// ---- What a star's place gives it (Phase 8) ----

	/** Home's star's age, billions of years: the sun's. */
	public static final double HOME_AGE = 4.6;
	/** How fast a spiral's metals fall off outward: tenfold over this share of its radius (as the Milky Way's). */
	private static final double METAL_FALL = 1.25;

	/**
	 * How rich in metals a system is, home's star's being 1 (Phase 8): a spiral's highest near its core and falling off
	 * toward its rim, an elliptical's rich all over, an irregular's poor; each star a little more or less than its place
	 * gives (the arrival systems' suns, number 0, none). Worked out from the catalog alone, so it changes no star.
	 */
	public static double metals(GalaxyShape shape, StarSystem star) {
		double out = star.index() == 0 ? arrivalShare(shape) : Math.hypot(star.x(), star.z()) / shape.radius();
		double spread = star.index() == 0 ? 0 : 0.12 * (2 * unit(star, 1) - 1);
		double byPlace = switch (shape.type()) {
			// Anchored so home's arrival (its share out of the home galaxy) is 1.
			case BARRED_SPIRAL, SPIRAL -> Math.pow(10, -(out - GalaxyShape.HOME.arrival()) / METAL_FALL);
			case ELLIPTICAL -> 1.6 * Math.pow(10, -0.3 * out);
			case IRREGULAR -> 0.35 * Math.pow(10, -0.3 * (out - 0.3));
		};
		return Math.clamp(byPlace * Math.pow(10, spread), 0.1, 3);
	}

	/**
	 * How old a system's star is, billions of years (Phase 8): blue giants and blue-white stars young (they keep to the
	 * arms, where stars form), white stars middling, red giants old; dwarfs old in a bulge or an elliptical, young in an
	 * irregular, of any age in a spiral's disk. The arrival systems' suns are as old as home's ({@link #HOME_AGE}).
	 */
	public static double age(GalaxyShape shape, StarSystem star) {
		if (star.index() == 0) {
			return HOME_AGE;
		}

		double u = unit(star, 2), out = Math.hypot(star.x(), star.z());
		boolean bulge = shape.type() == GalaxyShape.Type.ELLIPTICAL || shape.type().spiral() && out < 0.8 * shape.bar();
		return switch (star.kind()) {
			case BLUE_GIANT -> 0.005 + 0.045 * u;
			case BLUE_WHITE -> 0.05 + 0.75 * u;
			case WHITE -> 0.3 + 2.7 * u;
			case RED_GIANT -> 4 + 8 * u;
			default -> bulge ? 8 + 4.5 * u : shape.type() == GalaxyShape.Type.IRREGULAR ? 0.3 + 4.7 * u : 0.5 + 10.5 * u;
		};
	}

	/** How far out a galaxy's arrival system is, as a share of its radius. */
	private static double arrivalShare(GalaxyShape shape) {
		if (shape.type() == GalaxyShape.Type.IRREGULAR) {
			double[] lump = shape.biggestClump();
			return Math.hypot(lump[0], lump[1]) / shape.radius();
		}

		return shape.arrival();
	}

	/** A number from 0 to 1 of a star's own, for one thing about it ({@code which}): from where it is and its number, so the same on every side. */
	private static double unit(StarSystem star, int which) {
		long h = mix(Double.doubleToLongBits(star.x()) * 31 + Double.doubleToLongBits(star.z()) * 17 + star.index() * 0x9E3779B97F4A7C15L + which);
		return (h >>> 11) * 0x1.0p-53;
	}

	/** A seed of the galaxy's own from the home star's (so it is not the star's). */
	private static long mix(long seed) {
		long z = seed ^ 0x6A09E667F3BCC909L;
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}
}
