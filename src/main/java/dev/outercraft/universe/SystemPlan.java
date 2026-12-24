package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;

/**
 * How one system of a galaxy is laid out, unlike the next (worlds made since 2026-12-23, {@link SystemGenerator#RULES_VARIED};
 * before, all were laid out alike, whatever their star: as many planets, of any size anywhere, and one belt). What a system
 * is like follows from its star: a red dwarf's worlds are mostly small ones crowded close round it; a sun's small ones within
 * and giants with many moons far out, a belt between; a system rich in metals has more giants, an old, poor one few worlds at
 * all, a young one belts of rock that never came together.
 *
 * @param layout  how it is laid out
 * @param planets how many planets it asks for, twins being one (fewer if there is no room)
 * @param belts   how many belts of asteroids it has
 */
record SystemPlan(Layout layout, int planets, int belts) {
	enum Layout {
		/** Small and middling worlds close together, one after another from near the star on. */
		COMPACT,
		/** As home's: worlds here and there, the big ones mostly far out, a belt between. */
		CLASSIC,
		/** Two or three giants with many moons, and few other worlds. */
		GIANTS,
		/** One to three worlds, far apart. */
		SPARSE,
		/** Two or three belts, and a few worlds between them. */
		BELTS
	}

	/** Fewest and most planets of each layout. */
	private static final int[][] PLANETS = {{5, 8}, {SystemGenerator.MIN_PLANETS, SystemGenerator.MAX_PLANETS}, {3, 5}, {1, 3}, {2, 4}};
	/** How likely each layout has no belt, one, two and three. */
	private static final double[][] BELTS = {{0.6, 0.4}, {0, 0.75, 0.25}, {0.25, 0.6, 0.15}, {0.6, 0.4}, {0, 0, 0.5, 0.5}};

	/** Half-widths of planets at 1x: small, middling and big ones. */
	private static final int[][] SIZES = {{64, 80}, {96, 112, 128}, {144, 160, 176, 192}};
	/** Half-widths of moons at 1x. */
	private static final int[] MOON_SIZES = {24, 32, 40, 48};
	/** How many moons, from none on: of small planets, middling ones, big ones with ground, and giants. */
	private static final double[][] MOONS = {{0.4, 0.45, 0.15}, {0.2, 0.45, 0.35}, {0.1, 0.3, 0.4, 0.2}, {0, 0.05, 0.25, 0.4, 0.3}};
	/** How many a planet crowded close round its star has. */
	private static final double[] CROWDED_MOONS = {0.5, 0.4, 0.1};

	/** How many bodies a system may have, its star among them, with room for a planet's moons to be counted out. */
	private static final int MOST_BODIES = BodySpec.PER_SYSTEM;
	/** The other planets' orbits begin this much nearer the star than they did before. */
	static final double NEARER = 0.7;
	/** How much of an oval planets' orbits are at most: less where they are crowded. */
	private static final double ECCENTRICITY = 0.05, CROWDED_ECCENTRICITY = 0.02;
	/** Giants' places, by how warm it is there: past the frost line. */
	private static final double GIANTS_COLDEST = 0.34, GIANTS_WARMEST = 0.64;

	/** The plan of the home system, or another galaxy's first: like a sun's, with one belt always. */
	static SystemPlan home(int planets) {
		return new SystemPlan(Layout.CLASSIC, planets, 1);
	}

	/** The plan of the system round another star. */
	static SystemPlan of(SystemTraits star, Random random) {
		double[] chances = switch (star.kind()) {
			case RED_DWARF -> new double[] {0.5, 0.14, 0.08, 0.14, 0.14};
			case ORANGE_DWARF -> new double[] {0.25, 0.4, 0.12, 0.1, 0.13};
			case YELLOW_DWARF -> new double[] {0.1, 0.5, 0.18, 0.1, 0.12};
			case WHITE -> new double[] {0.05, 0.45, 0.2, 0.1, 0.2};
			case BLUE_WHITE -> new double[] {0, 0.3, 0.25, 0.15, 0.3};
			case BLUE_GIANT -> new double[] {0, 0.15, 0.25, 0.25, 0.35};
			case RED_GIANT -> new double[] {0, 0.3, 0.35, 0.25, 0.1};
		};
		chances[Layout.GIANTS.ordinal()] *= Math.pow(Math.clamp(star.metals(), 0.4, 2), 1.5);
		chances[Layout.SPARSE.ordinal()] *= (1 + star.oldness()) * (star.metals() < 0.6 ? 1.6 : 1);
		chances[Layout.BELTS.ordinal()] *= 1 + 2 * star.youth();
		int layout = pick(random, chances);
		int planets = PLANETS[layout][0] + random.nextInt(PLANETS[layout][1] - PLANETS[layout][0] + 1);
		return new SystemPlan(Layout.values()[layout], planets, pick(random, BELTS[layout]));
	}

	/** What a system's planets are placed by. */
	record Room(List<BodySpec> bodies, BodySpec star, Set<String> names, long seed, double scale, double orbits, double light, double spread) {
		/** How big regions of influence are, as a share of the usual: smaller below 1x orbits. */
		double regions() {
			return Math.min(1, Math.max(orbits, 0.5));
		}

		/** How far from the star it is this warm, blocks. */
		double where(double warmth) {
			double k = Math.pow(light, 0.25) / warmth;
			return GravityField.HOME_ORBIT_RADIUS * scale * orbits * k * k;
		}

		/** How warm it is this far from the star, against Cradle ({@link PlanetType#warmth}). */
		double warmth(double distance) {
			return Math.pow(light, 0.25) * Math.sqrt(GravityField.HOME_ORBIT_RADIUS * scale * orbits / distance);
		}

		double inner() {
			return SystemGenerator.INNERMOST * NEARER * spread * scale * orbits;
		}

		double outer() {
			return SystemGenerator.OUTERMOST * spread * scale * orbits;
		}

		boolean full() {
			return bodies.size() >= MOST_BODIES;
		}
	}

	/**
	 * Adds the plan's planets with their moons to a system that has its star (and Cradle, Pebble and twins, where it has them),
	 * each where it fits.
	 *
	 * @param reserved how far out from Cradle no planet may come (0 for no such rule)
	 */
	void fill(Room room, Random random, double reserved) {
		int placed = 0;

		if (layout == Layout.COMPACT) {
			placed = crowd(room, random);
		}

		// (Each candidate draws from a sequence of its own, so one that does not fit changes none after it.)
		for (int candidate = 0; candidate < planets + 12 && count(room.bodies()) < planets; candidate++) {
			Random own = new Random(random.nextLong());

			if (layout == Layout.COMPACT && placed > 0 && candidate > 2) {
				return;
			}

			boolean giant = layout == Layout.GIANTS && candidate < 3;
			add(room, own, giant, reserved);
		}
	}

	/** Planets one after another outward from near the star, each as near the last as their skies allow. Returns how many. */
	private int crowd(Room room, Random random) {
		double clearance = SystemGenerator.CLEARANCE * room.scale(), edge = 3 * room.star().scorchRadius();
		int added = 0, before = count(room.bodies());

		for (int k = 0; k < planets - before && !room.full(); k++) {
			Random own = new Random(random.nextLong());
			double about = edge + 1500 * room.scale() * room.regions();
			int size = size(own, room.warmth(about));
			int moons = pick(own, CROWDED_MOONS);
			Made made = make(room, own, size, moons);
			double e = own.nextDouble() * CROWDED_ECCENTRICITY;
			double distance = (edge + made.influence() + clearance + 1) / (1 - e) * (1 + 0.12 * own.nextDouble() * own.nextDouble());

			// Past whatever is there already (twins).
			for (int past = 0; past < 24 && !fits(room, made, distance, e, 0, own.nextLong()); past++) {
				distance += made.influence() / 2;
			}

			if (distance * (1 + e) + made.influence() > room.outer() || !put(room, own, made, distance, e, 0)) {
				break;
			}

			BodySpec planet = room.bodies().get(made.index());
			edge = planet.orbit().apoapsis() + Universe.influenceRadius(planet);
			added++;
		}

		return added;
	}

	/** One planet somewhere it fits, its size by how warm it is there; smaller, or with fewer moons, where there is less room. */
	private void add(Room room, Random random, boolean giant, double reserved) {
		if (room.full()) {
			return;
		}

		double nearest = giant ? Math.max(room.inner(), room.where(GIANTS_WARMEST)) : room.inner();
		double farthest = giant ? Math.min(room.outer(), room.where(GIANTS_COLDEST)) : room.outer();

		if (nearest >= farthest) {
			// (A star so bright, or so dim, that nowhere here is as cold as giants need, or as warm.)
			nearest = room.inner();
			farthest = room.outer();
			giant = false;
		}

		for (int attempt = 0; attempt < 14; attempt++) {
			double distance = nearest * Math.pow(farthest / nearest, random.nextDouble()), warmth = room.warmth(distance);
			double e = random.nextDouble() * ECCENTRICITY;
			int size = giant ? 160 + 16 * random.nextInt(3) : size(random, warmth);
			long turned = random.nextLong(), moonsSeed = random.nextLong();
			boolean gas = size >= PlanetType.BIG && warmth < PlanetType.FROST_LINE;
			int moons = pick(random, MOONS[gas ? 3 : size <= PlanetType.SMALL ? 0 : size >= PlanetType.BIG ? 2 : 1]);

			// As drawn; then without the outer moons; then smaller and alone (but for giants, which look elsewhere).
			for (int[] tried : giant ? new int[][] {{size, moons}, {size, moons - 1}, {size, 1}}
					: new int[][] {{size, moons}, {size, moons - 1}, {size, 0}, {Math.max(64, size - 32), 0}, {64, 0}}) {
				if (tried[1] < 0) {
					continue;
				}

				Made made = make(room, new Random(moonsSeed), tried[0], tried[1]);

				if (distance < reserved && distance > room.bodies().get(SystemGenerator.HOME).orbit().semiMajorAxis() || !fits(room, made, distance, e, 0.06, turned)) {
					continue;
				}

				put(room, new Random(turned), made, distance, e, 0.06);
				return;
			}
		}
	}

	/** A planet and its moons still without a place: how far its region reaches with them. */
	private record Made(int index, int halfWidth, double influence, List<Orbit> moons, List<Integer> moonSizes) {
	}

	/** Moons from the inside out, each clear of the planet's sky and of the one within it, as many of this many as there is room for. */
	private static Made make(Room room, Random random, int size, int moons) {
		double scale = room.scale(), clearance = SystemGenerator.CLEARANCE * scale;
		int index = room.bodies().size(), halfWidth = WorldScale.halfWidth(size, scale);
		double ceiling = BodySpec.ceilingRadius(halfWidth), edge = ceiling + clearance;
		List<Orbit> orbits = new ArrayList<>();
		List<Integer> sizes = new ArrayList<>();

		for (int m = 0; m < moons && index + orbits.size() + 1 < MOST_BODIES; m++) {
			// (Big worlds hold on to bigger moons; tiny ones are few.)
			int drawn = random.nextDouble() < 0.12 ? 0 : 1 + (int) (Math.pow(random.nextDouble(), size >= PlanetType.BIG ? 0.8 : 1.4) * (MOON_SIZES.length - 1));
			int moon = WorldScale.halfWidth(MOON_SIZES[drawn], scale);
			double e = random.nextDouble() * 0.04, reach = BodySpec.usualInfluence(BodySpec.Kind.MOON, moon) * room.regions();
			double distance = (edge + reach) / (1 - e) * (1 + 0.3 * random.nextDouble()) + 1;
			Orbit orbit = new Orbit(index, distance, e, random.nextDouble() * 0.12, random.nextDouble() * 2 * Math.PI, random.nextDouble() * 2 * Math.PI,
					random.nextDouble() * 2 * Math.PI);

			if (distance > SystemGenerator.MOON_REACH * ceiling) {
				break;
			}

			orbits.add(orbit);
			sizes.add(moon);
			edge = orbit.apoapsis() + reach + clearance;
		}

		double influence = Math.max(BodySpec.usualInfluence(BodySpec.Kind.PLANET, halfWidth) * room.regions(), orbits.isEmpty() ? 0 : edge + 1);
		return new Made(index, halfWidth, influence, orbits, sizes);
	}

	/** The planet of these measures on an orbit this far out. */
	private static BodySpec planet(Room room, Made made, double distance, double eccentricity, double tilt, Random random, String name) {
		Orbit orbit = new Orbit(room.star().index(), distance, eccentricity, random.nextDouble() * tilt, random.nextDouble() * 2 * Math.PI, random.nextDouble() * 2 * Math.PI,
				random.nextDouble() * 2 * Math.PI);
		double day = SystemGenerator.SHORTEST_DAY * Math.pow(SystemGenerator.LONGEST_DAY / SystemGenerator.SHORTEST_DAY, random.nextDouble());
		return new BodySpec(made.index(), name, made.halfWidth(), SystemGenerator.bodySeed(room.seed(), made.index()), Math.max(4, made.halfWidth() / 7), BodySpec.Kind.PLANET, orbit,
				room.scale(), made.influence(), GravityField.usualMu(BodySpec.Kind.PLANET, made.halfWidth(), room.scale()),
				Spin.forDay(day, SystemGenerator.meanMotion(orbit, room.star().mu()), random.nextDouble() * 2 * Math.PI), room.orbits());
	}

	private static boolean fits(Room room, Made made, double distance, double eccentricity, double tilt, long turned) {
		// (Its name is not drawn yet: only its orbit and its region count.)
		return SystemGenerator.fits(room.bodies(), planet(room, made, distance, eccentricity, tilt, new Random(turned), "?"));
	}

	/** Puts a planet and its moons there, if it fits. */
	private static boolean put(Room room, Random random, Made made, double distance, double eccentricity, double tilt) {
		BodySpec planet = planet(room, made, distance, eccentricity, tilt, random, SystemGenerator.name(random, room.names()));

		if (!SystemGenerator.fits(room.bodies(), planet)) {
			return false;
		}

		room.bodies().add(planet);

		for (int m = 0; m < made.moons().size() && !room.full(); m++) {
			int index = room.bodies().size(), size = made.moonSizes().get(m);
			Orbit orbit = made.moons().get(m);
			CubeFace near = CubeFace.ALL[random.nextInt(CubeFace.ALL.length)];
			BodySpec moon = new BodySpec(index, SystemGenerator.name(random, room.names()), size, SystemGenerator.bodySeed(room.seed(), index), Math.max(3, size / 8), BodySpec.Kind.MOON,
					orbit, room.scale(), BodySpec.usualInfluence(BodySpec.Kind.MOON, size) * room.regions(), GravityField.usualMu(BodySpec.Kind.MOON, size, room.scale()),
					SystemGenerator.locked(orbit, planet.mu(), near), room.orbits());

			if (SystemGenerator.fits(room.bodies(), moon)) {
				room.bodies().add(moon);
			}
		}

		return true;
	}

	/** How big a planet is where it is this warm (half-width at 1x): mostly small near the star, big past the frost line. */
	private int size(Random random, double warmth) {
		double big = warmth < PlanetType.FROST_LINE ? 0.5 : warmth < 0.85 ? 0.3 : 0.2, small = warmth > PlanetType.WARM ? 0.45 : 0.3;

		switch (layout) {
			case COMPACT -> {
				big *= 0.15;
				small *= 1.3;
			}
			case BELTS -> small *= 1.4;
			default -> {
			}
		}

		double roll = random.nextDouble();
		int[] sizes = SIZES[roll < big ? 2 : roll < big + (1 - big) * small ? 0 : 1];
		return sizes[random.nextInt(sizes.length)];
	}

	/** How many planets there are, Cradle aside, twins counting as one. */
	private static int count(List<BodySpec> bodies) {
		return (int) bodies.stream().filter(b -> b.kind() == BodySpec.Kind.PLANET && !b.isSecondTwin() && !b.isCradle()).count();
	}

	private static int pick(Random random, double[] chances) {
		double total = 0;

		for (double chance : chances) {
			total += chance;
		}

		double roll = random.nextDouble() * total;

		for (int i = 0; i < chances.length; i++) {
			roll -= chances[i];

			if (roll < 0) {
				return i;
			}
		}

		return chances.length - 1;
	}
}
