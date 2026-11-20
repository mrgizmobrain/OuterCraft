package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

import org.joml.Vector3d;

import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;

/**
 * Builds a star system from a seed and the world's size: the star, its planets and their moons, with
 * their sizes, orbits and days.
 *
 * <p>The home system is the same in its first three bodies in every world, so that new players always
 * start in the same, tested situation: the home planet Cradle (index 0), its moon Pebble (index 1) and
 * the star Lantern (index 2) that Cradle circles. Everything after that is generated: four to seven more
 * planets (as many as fit, about five on average), each with up to three moons, placed wherever they fit. Their terrain differs per world
 * anyway, through each body's terrain seed. Systems round other stars (Phase 7) will come from the
 * same rules with their own seeds.
 *
 * <p>Every planet turns about its cube's diagonal (see {@link Spin}): Cradle's day lasts 20 minutes,
 * the others' between 10 and 40. Every moon keeps one face toward its planet, as ours does.
 *
 * <p>Every size and distance is the world's size ({@link WorldScale}) times the original. Each planet
 * draws its choices from a random sequence of its own, so the same seed gives the same planets at
 * every size; skies keep some height whatever the size, though, so regions of influence shrink less
 * than distances do, and small worlds may have room for fewer planets and moons.
 *
 * <p>Every result is checked so that bodies never get in each other's way: no body's region of
 * influence ({@link Universe#influenceRadius}) overlaps another's, and each moon's region fits
 * inside its planet's, clear of the planet's own ceiling.
 */
public final class SystemGenerator {
	public static final int HOME = 0, HOME_MOON = 1, STAR = 2;

	/** Room left between neighboring regions of influence, in blocks, at 1x. */
	static final double CLEARANCE = 100;

	/**
	 * Half-widths of Cradle, Pebble and Lantern at 1x. Pebble looks about a third wider than Lantern from
	 * Cradle, so it can hide the star completely: there are total eclipses (see {@link Eclipses}).
	 */
	public static final int HOME_HALF_WIDTH = 128, HOME_MOON_HALF_WIDTH = 64, STAR_HALF_WIDTH = 192;

	/** Cradle's day, sunrise to sunrise: 20 minutes, a normal Minecraft day, at every world size. */
	public static final double HOME_DAY_TICKS = 24000;

	/** How far Pebble is from Cradle at 1x: far enough for a month of several days. */
	static final double PEBBLE_DISTANCE = 5200;

	private static final double PEBBLE_ECCENTRICITY = 0.02;

	/** Closest and farthest the other planets' orbits may be from the star, at 1x (Cradle's is 20000). */
	static final double INNERMOST = 8000, OUTERMOST = 62000;

	/**
	 * How many planets besides Cradle a system asks for. Each needs a ring of its own (no two regions of
	 * influence may ever touch), and the orbits between {@link #INNERMOST} and {@link #OUTERMOST} hold
	 * about six, so the most are not always found room for.
	 */
	static final int MIN_PLANETS = 4, MAX_PLANETS = 7;

	/** Shortest and longest day of the other planets, in ticks: 10 to 40 minutes. */
	static final double SHORTEST_DAY = 12000, LONGEST_DAY = 48000;

	/** Farthest out a moon may orbit, in its planet's ceilings. */
	static final double MOON_REACH = 8;

	private static final double MAX_PLANET_ECCENTRICITY = 0.05, MAX_MOON_ECCENTRICITY = 0.04;

	/** The star turns once in this many ticks at 1x; nothing stands on it, it only shows. */
	private static final double STAR_TURN = 120000;

	private static final int[] PLANET_SIZES = {64, 96, 128, 160, 192};
	private static final int[] MOON_SIZES = {32, 48};
	/** How many moons a generated planet has: the chance of 0, 1, 2 and 3. */
	private static final double[] MOON_COUNT = {0.3, 0.35, 0.25, 0.1};

	private static final String[] FIRST = {"Ar", "Bel", "Cor", "Dun", "Esk", "Fen", "Gal", "Hol", "Iv", "Jor", "Kel", "Lum", "Mar", "Nor", "Os", "Pell",
			"Quil", "Rav", "Sol", "Tam", "Ul", "Vey", "Wen", "Yor", "Zan"};
	private static final String[] LAST = {"a", "ane", "eth", "ia", "is", "mere", "mont", "ock", "on", "or", "os", "rin", "ta", "ule", "wick", "yx"};

	private SystemGenerator() {
	}

	/** The home system of a world of the original size. */
	public static List<BodySpec> generate(long worldSeed) {
		return generate(worldSeed, 1);
	}

	/** The home system of a world of a given size ({@link WorldScale}). */
	public static List<BodySpec> generate(long worldSeed, double scale) {
		Random random = new Random(worldSeed ^ 0x5DEECE66DL);
		List<BodySpec> bodies = new ArrayList<>();
		Set<String> names = new HashSet<>(Set.of("cradle", "pebble", "lantern"));
		int home = WorldScale.halfWidth(HOME_HALF_WIDTH, scale), moon = WorldScale.halfWidth(HOME_MOON_HALF_WIDTH, scale);
		double clearance = CLEARANCE * scale;
		BodySpec star = new BodySpec(STAR, "Lantern", WorldScale.halfWidth(STAR_HALF_WIDTH, scale), bodySeed(worldSeed, STAR), 0, BodySpec.Kind.STAR, null, scale,
				Double.POSITIVE_INFINITY, GravityField.starMu(scale), new Spin(2 * Math.PI / (STAR_TURN * WorldScale.speed(scale)), 0));
		double homeAngle = random.nextDouble() * 2 * Math.PI;
		Orbit homeOrbit = new Orbit(STAR, GravityField.HOME_ORBIT_RADIUS * scale, 0.01, 0, 0, 0, homeAngle);
		double homeMu = GravityField.usualMu(BodySpec.Kind.PLANET, home, scale);

		// Pebble is as far out as it is at 1x, times the world's size; but every sky keeps some height
		// whatever the size, so in small worlds Pebble moves out until its region clears Cradle's sky,
		// and Cradle's region grows to hold it.
		double moonReach = BodySpec.usualInfluence(BodySpec.Kind.MOON, moon);
		double moonDistance = Math.max(PEBBLE_DISTANCE * scale, (BodySpec.ceilingRadius(home) + clearance + moonReach) / (1 - PEBBLE_ECCENTRICITY) + 1);
		double homeReach = Math.max(BodySpec.usualInfluence(BodySpec.Kind.PLANET, home), moonDistance * (1 + PEBBLE_ECCENTRICITY) + moonReach + clearance + 1);
		Orbit moonOrbit = new Orbit(HOME, moonDistance, PEBBLE_ECCENTRICITY, 0.05, random.nextDouble() * 2 * Math.PI, random.nextDouble() * 2 * Math.PI,
				random.nextDouble() * 2 * Math.PI);
		double moonMu = GravityField.usualMu(BodySpec.Kind.MOON, moon, scale);

		bodies.add(new BodySpec(HOME, "Cradle", home, bodySeed(worldSeed, HOME), amplitude(20, scale, home), BodySpec.Kind.PLANET, homeOrbit, scale, homeReach,
				homeMu, Spin.forDay(HOME_DAY_TICKS, meanMotion(homeOrbit, star.mu()), random.nextDouble() * 2 * Math.PI)));
		// Cradle shows Pebble's top face, so whoever lands there first sees Cradle hanging in its sky.
		bodies.add(new BodySpec(HOME_MOON, "Pebble", moon, bodySeed(worldSeed, HOME_MOON), amplitude(6, scale, moon), BodySpec.Kind.MOON, moonOrbit, scale,
				moonReach, moonMu, locked(moonOrbit, homeMu, CubeFace.POS_Y)));
		bodies.add(star);

		int wanted = MIN_PLANETS + random.nextInt(MAX_PLANETS - MIN_PLANETS + 1);

		// Each candidate draws everything it needs from its own sequence, so one that does not fit
		// does not change the ones after it.
		for (int candidate = 0; candidate < wanted + 12 && countPlanets(bodies) - 1 < wanted; candidate++) {
			addPlanet(bodies, star, new Random(random.nextLong()), names, worldSeed, scale);
		}

		return List.copyOf(bodies);
	}

	/**
	 * Tries to add one generated planet with its moons: picks its size, day and moons, works out how
	 * far its region of influence must reach to hold them, then looks for an orbit where it fits.
	 */
	private static void addPlanet(List<BodySpec> bodies, BodySpec star, Random random, Set<String> names, long worldSeed, double scale) {
		int index = bodies.size();
		int size = WorldScale.halfWidth(PLANET_SIZES[random.nextInt(PLANET_SIZES.length)], scale);
		double mu = GravityField.usualMu(BodySpec.Kind.PLANET, size, scale);
		double ceiling = BodySpec.ceilingRadius(size), clearance = CLEARANCE * scale;
		double day = SHORTEST_DAY * Math.pow(LONGEST_DAY / SHORTEST_DAY, random.nextDouble());
		double phase = random.nextDouble() * 2 * Math.PI;
		String name = name(random, names);

		// Moons, from the inside out: each clear of the planet's sky and of the moon inside it.
		List<Orbit> moonOrbits = new ArrayList<>();
		List<Integer> moonSizes = new ArrayList<>();
		double outerEdge = ceiling + clearance;
		int moonCount = pick(random, MOON_COUNT);

		for (int m = 0; m < moonCount; m++) {
			int moonSize = WorldScale.halfWidth(MOON_SIZES[random.nextInt(MOON_SIZES.length)], scale);
			double e = random.nextDouble() * MAX_MOON_ECCENTRICITY;
			double reach = BodySpec.usualInfluence(BodySpec.Kind.MOON, moonSize);
			double distance = (outerEdge + reach) / (1 - e) * (1 + 0.3 * random.nextDouble()) + 1;
			Orbit orbit = new Orbit(index, distance, e, random.nextDouble() * 0.1, random.nextDouble() * 2 * Math.PI, random.nextDouble() * 2 * Math.PI,
					random.nextDouble() * 2 * Math.PI);

			if (distance > MOON_REACH * ceiling) {
				break;
			}

			moonOrbits.add(orbit);
			moonSizes.add(moonSize);
			outerEdge = orbit.apoapsis() + reach + clearance;
		}

		double influence = Math.max(BodySpec.usualInfluence(BodySpec.Kind.PLANET, size), moonOrbits.isEmpty() ? 0 : outerEdge + 1);

		// Anywhere between the innermost and outermost orbits, evenly by ratio of distance; the first that fits.
		for (int attempt = 0; attempt < 12; attempt++) {
			double distance = INNERMOST * Math.pow(OUTERMOST / INNERMOST, random.nextDouble()) * scale;
			Orbit orbit = new Orbit(STAR, distance, random.nextDouble() * MAX_PLANET_ECCENTRICITY, random.nextDouble() * 0.06, random.nextDouble() * 2 * Math.PI,
					random.nextDouble() * 2 * Math.PI, random.nextDouble() * 2 * Math.PI);
			BodySpec planet = new BodySpec(index, name, size, bodySeed(worldSeed, index), Math.max(4, size / 7), BodySpec.Kind.PLANET, orbit, scale, influence, mu,
					Spin.forDay(day, meanMotion(orbit, star.mu()), phase));

			if (!fits(bodies, planet)) {
				continue;
			}

			bodies.add(planet);

			for (int m = 0; m < moonOrbits.size(); m++) {
				int moonIndex = bodies.size(), moonSize = moonSizes.get(m);
				Orbit moonOrbit = moonOrbits.get(m);
				CubeFace near = CubeFace.values()[random.nextInt(CubeFace.values().length)];
				BodySpec moon = new BodySpec(moonIndex, name(random, names), moonSize, bodySeed(worldSeed, moonIndex), Math.max(3, moonSize / 8), BodySpec.Kind.MOON,
						moonOrbit, scale, BodySpec.usualInfluence(BodySpec.Kind.MOON, moonSize),
						GravityField.usualMu(BodySpec.Kind.MOON, moonSize, scale), locked(moonOrbit, mu, near));

				if (fits(bodies, moon)) {
					bodies.add(moon);
				}
			}

			return;
		}
	}

	/** Radians a tick an orbit goes round, on average. */
	static double meanMotion(Orbit orbit, double parentMu) {
		return 2 * Math.PI / orbit.period(parentMu);
	}

	/**
	 * The spin of a moon that keeps one face toward its planet: once round per orbit, with the middle of
	 * {@code near}'s side of the moon facing the planet at closest approach, and so, give or take a small
	 * wobble from the slightly oval orbit, all the time.
	 */
	static Spin locked(Orbit orbit, double parentMu, CubeFace near) {
		double rate = meanMotion(orbit, parentMu);
		// At closest approach the moon is exactly where an even turn puts it.
		double atPeriapsis = -orbit.meanAnomalyAtEpoch() / rate;
		Vector3d toPlanet = new Vector3d();
		orbit.stateAt(parentMu, atPeriapsis, toPlanet, null);
		toPlanet.negate();
		double wanted = angleAboutAxis(toPlanet), facing = angleAboutAxis(new Vector3d(near.normalX(), near.normalY(), near.normalZ()));
		return new Spin(rate, wanted - facing - rate * atPeriapsis);
	}

	/** The angle of a direction round {@link Spin#AXIS}, from a fixed reference direction square to it. */
	private static double angleAboutAxis(Vector3d v) {
		Vector3d k = new Vector3d(Spin.AXIS);
		Vector3d u = new Vector3d(1, -1, 0).normalize(), w = new Vector3d(k).cross(u);
		return Math.atan2(v.dot(w), v.dot(u));
	}

	private static int pick(Random random, double[] chances) {
		double roll = random.nextDouble();

		for (int i = 0; i < chances.length; i++) {
			roll -= chances[i];

			if (roll < 0) {
				return i;
			}
		}

		return chances.length - 1;
	}

	/** A body's tallest hill at a world size: scaled like everything else, but never more than half its half-width. */
	private static int amplitude(int base, double scale, int halfWidth) {
		return Math.min(halfWidth / 2, Math.max(1, (int) Math.round(base * scale)));
	}

	/**
	 * How far from the star any body's region of influence can reach in a world of this size: the
	 * outermost orbit at its farthest, plus the biggest region a planet can have (the biggest planet
	 * with a moon as far out as moons go). Space plots are sized from it.
	 */
	public static double reach(double scale) {
		double ceiling = BodySpec.ceilingRadius(WorldScale.halfWidth(PLANET_SIZES[PLANET_SIZES.length - 1], scale));
		double moonReach = BodySpec.usualInfluence(BodySpec.Kind.MOON, WorldScale.halfWidth(MOON_SIZES[MOON_SIZES.length - 1], scale));
		double region = Math.max(6 * ceiling, MOON_REACH * ceiling * (1 + MAX_MOON_ECCENTRICITY) + moonReach + CLEARANCE * scale + 1);
		double farthest = Math.max(OUTERMOST * (1 + MAX_PLANET_ECCENTRICITY), GravityField.HOME_ORBIT_RADIUS * 1.01) * scale;
		return farthest + region + CLEARANCE * scale;
	}

	private static int countPlanets(List<BodySpec> bodies) {
		return (int) bodies.stream().filter(b -> b.kind() == BodySpec.Kind.PLANET).count();
	}

	/** Whether a new body can join the system without its region of influence getting in anyone's way. */
	static boolean fits(List<BodySpec> bodies, BodySpec candidate) {
		Orbit orbit = candidate.orbit();
		BodySpec parent = bodies.get(orbit.parent());
		double influence = Universe.influenceRadius(candidate);
		double clearance = CLEARANCE * candidate.scale();

		if (parent.isStar()) {
			// Not too close to the star.
			if (orbit.periapsis() - influence < parent.scorchRadius() * 3) {
				return false;
			}
		} else {
			// A moon's region must sit inside its planet's, clear of the planet's own ceiling.
			double parentInfluence = Universe.influenceRadius(parent);

			if (orbit.periapsis() - influence < parent.ceilingRadius() + clearance || orbit.apoapsis() + influence > parentInfluence - clearance) {
				return false;
			}
		}

		// Nothing else with the same parent may come near it at any point of either orbit.
		for (BodySpec other : bodies) {
			if (other.orbit() == null || other.orbit().parent() != orbit.parent()) {
				continue;
			}

			double otherInfluence = Universe.influenceRadius(other);
			boolean inside = orbit.apoapsis() + influence + clearance < other.orbit().periapsis() - otherInfluence;
			boolean outside = orbit.periapsis() - influence - clearance > other.orbit().apoapsis() + otherInfluence;

			if (!inside && !outside) {
				return false;
			}
		}

		return true;
	}

	private static String name(Random random, Set<String> taken) {
		while (true) {
			String name = FIRST[random.nextInt(FIRST.length)] + LAST[random.nextInt(LAST.length)];

			if (taken.add(name.toLowerCase(Locale.ROOT))) {
				return name;
			}
		}
	}

	static long bodySeed(long worldSeed, int index) {
		long z = worldSeed + 0x9E3779B97F4A7C15L * (index + 1);
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}
}
