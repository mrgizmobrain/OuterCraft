package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

import dev.outercraft.physics.GravityField;

/**
 * Builds a world's solar system from its seed.
 *
 * <p>The first three bodies are the same in every world, so that new players always start in the
 * same, tested situation: the home planet Cradle (index 0), its moon Pebble (index 1) and the star
 * Lantern (index 2) that Cradle circles. Everything after that is generated: two to four more
 * planets, some with a moon, with seeded sizes, distances and orbits. Their terrain differs per
 * world anyway, through each body's terrain seed.
 *
 * <p>Every result is checked so that bodies never get in each other's way: no body's region of
 * influence ({@link Universe#influenceRadius}) overlaps another's, and each moon's region fits
 * inside its planet's, clear of the planet's own ceiling.
 */
public final class SystemGenerator {
	public static final int HOME = 0, HOME_MOON = 1, STAR = 2;

	/** Room left between neighbouring regions of influence, in blocks. */
	static final double CLEARANCE = 100;

	/** Distances from the star that extra planets may be placed at (the home planet is at 10000). Each
	 * planet's region of influence is a few thousand blocks across, so they have to be this far apart. */
	private static final double[] PLANET_SLOTS = {4600, 16200, 22400, 28600};

	private static final int[] PLANET_SIZES = {64, 96, 128, 160, 192};
	private static final int[] MOON_SIZES = {32, 48};

	private static final String[] FIRST = {"Ar", "Bel", "Cor", "Dun", "Esk", "Fen", "Gal", "Hol", "Iv", "Jor", "Kel", "Lum", "Mar", "Nor", "Os", "Pell",
			"Quil", "Rav", "Sol", "Tam", "Ul", "Vey", "Wen", "Yor", "Zan"};
	private static final String[] LAST = {"a", "ane", "eth", "ia", "is", "mere", "mont", "ock", "on", "or", "os", "rin", "ta", "ule", "wick", "yx"};

	private SystemGenerator() {
	}

	public static List<BodySpec> generate(long worldSeed) {
		Random random = new Random(worldSeed ^ 0x5DEECE66DL);
		List<BodySpec> bodies = new ArrayList<>();
		Set<String> names = new HashSet<>(Set.of("cradle", "pebble", "lantern"));

		bodies.add(new BodySpec(HOME, "Cradle", 128, bodySeed(worldSeed, HOME), 20, BodySpec.Kind.PLANET,
				new Orbit(STAR, GravityField.HOME_ORBIT_RADIUS, 0.01, 0, 0, 0, random.nextDouble() * 2 * Math.PI)));
		bodies.add(new BodySpec(HOME_MOON, "Pebble", 48, bodySeed(worldSeed, HOME_MOON), 6, BodySpec.Kind.MOON,
				new Orbit(HOME, 1250, 0.02, 0.05, random.nextDouble() * 2 * Math.PI, random.nextDouble() * 2 * Math.PI, random.nextDouble() * 2 * Math.PI)));
		bodies.add(new BodySpec(STAR, "Lantern", 256, bodySeed(worldSeed, STAR), 0, BodySpec.Kind.STAR, null));

		List<Double> slots = new ArrayList<>();

		for (double slot : PLANET_SLOTS) {
			slots.add(slot);
		}

		int wanted = 2 + random.nextInt(3);

		while (countPlanets(bodies) - 1 < wanted && !slots.isEmpty()) {
			double distance = slots.remove(random.nextInt(slots.size())) * (0.93 + 0.14 * random.nextDouble());
			int size = PLANET_SIZES[random.nextInt(PLANET_SIZES.length)];
			int index = bodies.size();
			Orbit orbit = new Orbit(STAR, distance, random.nextDouble() * 0.05, random.nextDouble() * 0.06, random.nextDouble() * 2 * Math.PI,
					random.nextDouble() * 2 * Math.PI, random.nextDouble() * 2 * Math.PI);
			BodySpec planet = new BodySpec(index, name(random, names), size, bodySeed(worldSeed, index), Math.max(4, size / 7), BodySpec.Kind.PLANET, orbit);

			if (!fits(bodies, planet)) {
				continue;
			}

			bodies.add(planet);

			if (random.nextDouble() < 0.6) {
				addMoon(bodies, planet, random, names, worldSeed);
			}
		}

		return List.copyOf(bodies);
	}

	private static void addMoon(List<BodySpec> bodies, BodySpec planet, Random random, Set<String> names, long worldSeed) {
		int size = MOON_SIZES[random.nextInt(MOON_SIZES.length)];
		int index = bodies.size();

		// Try a few distances, from close in to far out, and keep the first that fits.
		for (int attempt = 0; attempt < 8; attempt++) {
			double distance = planet.ceilingRadius() * (2.2 + attempt * 0.5 + random.nextDouble() * 0.3);
			Orbit orbit = new Orbit(planet.index(), distance, random.nextDouble() * 0.04, random.nextDouble() * 0.1, random.nextDouble() * 2 * Math.PI,
					random.nextDouble() * 2 * Math.PI, random.nextDouble() * 2 * Math.PI);
			BodySpec moon = new BodySpec(index, name(random, names), size, bodySeed(worldSeed, index), Math.max(3, size / 8), BodySpec.Kind.MOON, orbit);

			if (fits(bodies, moon)) {
				bodies.add(moon);
				return;
			}
		}
	}

	private static int countPlanets(List<BodySpec> bodies) {
		return (int) bodies.stream().filter(b -> b.kind() == BodySpec.Kind.PLANET).count();
	}

	/** Whether a new body can join the system without its region of influence getting in anyone's way. */
	static boolean fits(List<BodySpec> bodies, BodySpec candidate) {
		Orbit orbit = candidate.orbit();
		BodySpec parent = bodies.get(orbit.parent());
		double influence = Universe.influenceRadius(candidate);

		if (parent.isStar()) {
			// Not too close to the star.
			if (orbit.periapsis() - influence < parent.scorchRadius() * 3) {
				return false;
			}
		} else {
			// A moon's region must sit inside its planet's, clear of the planet's own ceiling.
			double parentInfluence = Universe.influenceRadius(parent);

			if (orbit.periapsis() - influence < parent.ceilingRadius() + CLEARANCE || orbit.apoapsis() + influence > parentInfluence - CLEARANCE) {
				return false;
			}
		}

		// Nothing else with the same parent may come near it at any point of either orbit.
		for (BodySpec other : bodies) {
			if (other.orbit() == null || other.orbit().parent() != orbit.parent()) {
				continue;
			}

			double otherInfluence = Universe.influenceRadius(other);
			boolean inside = orbit.apoapsis() + influence + CLEARANCE < other.orbit().periapsis() - otherInfluence;
			boolean outside = orbit.periapsis() - influence - CLEARANCE > other.orbit().apoapsis() + otherInfluence;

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
