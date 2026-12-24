package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;

/**
 * Twin planets (Phase 9): two planets circling each other, while the middle they share goes round the star as one planet
 * would. Home has a pair, next out from Cradle, and so has about one other system in five.
 *
 * <p>They are locked face to face, as a moon is to its planet: from the side toward it the other never sets, and it fills
 * a good part of the sky. They are as near each other as they can be ({@link Measures}), and how near and how hard they pull
 * say how fast they go round (Kepler's third law): that is their day, much shorter than Cradle's. So near, each also
 * lightens the gravity under it on the other's ground ({@link dev.outercraft.physics.BodyGravity#lift}).
 *
 * <p>Their path round each other is tilted ({@link #TILT}) from the plane everything goes round the star in. So each swings
 * up and down the other's sky over a day, and hides the star from it only in two seasons of their year, when the star is
 * near the line where path and plane cross; the rest of the year it passes above or below.
 *
 * <p>In the data the bigger, the pair's first, goes round the star, and the second round the first ({@link BodySpec#twin});
 * {@link Universe#stateOf(BodySpec, double, org.joml.Vector3d, org.joml.Vector3d)} has both circle their middle. The first
 * holds the second's region of influence inside its own, as a planet holds a moon's. The second's reaches to where the two
 * pull equally hard, so whatever goes from one to the other is handed over there.
 *
 * <p>A pair has no moons, neither is ever a gas giant, and it counts as one of its system's planets.
 */
final class TwinPlanets {
	/** Half-widths of the two at 1x, the bigger first: a size of planet apart, which mostly makes them two kinds of world. */
	private static final int[][] SIZES = {{160, 128}, {128, 96}, {96, 64}};

	/** Home's: the bigger as big as Cradle. */
	private static final int[] HOME_SIZES = {128, 96};

	/** How likely a system is to have a pair, home's aside. */
	static final double CHANCE = 0.2;

	/** How far their path round each other is tilted, radians: enough, as near and wide as each looks to the other, that most of the year has no eclipses. */
	static final double TILT = Math.toRadians(25);

	/**
	 * How warm it is where home's pair is, against Cradle, if there is room for it that near: cool enough that the smaller is
	 * a desert about as often as not (nearer in it could hardly be), and warm enough for the bigger to be green.
	 */
	static final double HOME_WARMTH = 0.77;

	/** The face each keeps toward the other: the one arrivals come down on, so they find the twin in the sky. */
	static final CubeFace NEAR = CubeFace.POS_Y;

	/** How much of an oval, and how far tilted, the pair's orbit round the star is at most: little, so its seasons stay regular. */
	private static final double MOST_ECCENTRICITY = 0.03, MOST_INCLINATION = 0.02, HOME_ECCENTRICITY = 0.01;

	/** Orbits tried for a pair in another system, a third of them with each pair of sizes; and seeds tried for a planet there, and at home. */
	private static final int TRIES = 36, DRAWS = 40, HOME_DRAWS = 300;

	/** What a pair is drawn from, apart from the rest of its system, and where its planets' seeds are among the system's. */
	private static final long SALT = 0x7477_696E_7477_696EL;
	private static final int SEEDS = 30_000;

	private TwinPlanets() {
	}

	/**
	 * How far apart two planets circle each other, how far the regions of influence of each reach, and how far the first
	 * strays from the middle they share. They are as near as leaves the usual room between the first's sky and the second's
	 * region, which ends where the two pull equally hard, and some room in that region over the second's own sky.
	 */
	private record Measures(double apart, double firstReach, double secondReach, double swing) {
		/** For planets of these sizes (half-widths at 1x) in a world of this size. */
		static Measures of(int[] sizes, double scale) {
			double firstMu = mu(sizes[0], scale), secondMu = mu(sizes[1], scale), clearance = SystemGenerator.CLEARANCE * scale;
			double firstSky = BodySpec.ceilingRadius(WorldScale.halfWidth(sizes[0], scale)), secondSky = BodySpec.ceilingRadius(WorldScale.halfWidth(sizes[1], scale));
			// How much of the way between them is the second's.
			double share = Math.sqrt(secondMu) / (Math.sqrt(firstMu) + Math.sqrt(secondMu));
			double apart = Math.max((firstSky + clearance + 1) / (1 - share), (secondSky + clearance / 2) / share);
			return new Measures(apart, apart * (1 + share) + clearance + 1, apart * share, apart * secondMu / (firstMu + secondMu));
		}
	}

	/**
	 * Adds home's pair to Cradle, Pebble and the star, before any other planet: next out from Cradle, where it is as warm as
	 * {@link #HOME_WARMTH} or as near that as Cradle's region leaves room for. The bigger is green wherever it is warm enough
	 * for that, the smaller another kind of world.
	 *
	 * @param rules the world's generation rules ({@link SystemGenerator#RULES_CURRENT})
	 * @return how far the pair is from the star: no planet may come between Cradle and it. 0 if it could not be placed
	 */
	static double addHome(List<BodySpec> bodies, BodySpec star, Set<String> names, long worldSeed, double scale, double orbits, int rules) {
		Random random = new Random(worldSeed ^ SALT);
		BodySpec cradle = bodies.get(SystemGenerator.HOME);
		double clearance = SystemGenerator.CLEARANCE * scale, eccentricity = random.nextDouble() * HOME_ECCENTRICITY;
		double inner = cradle.orbit().apoapsis() + Universe.influenceRadius(cradle) + clearance;
		Measures m = Measures.of(HOME_SIZES, scale);
		double distance = Math.max(GravityField.HOME_ORBIT_RADIUS * scale * orbits / (HOME_WARMTH * HOME_WARMTH), (inner + m.firstReach() + m.swing()) / (1 - eccentricity) + 1);
		List<BodySpec> pair = pair(bodies, star, round(star, distance, eccentricity, random), HOME_SIZES, SystemGenerator.twinNames(random, names), scale, orbits, random);

		if (pair == null) {
			return 0;
		}

		double warmth = PlanetType.warmth(pair.getFirst(), 1);
		// Where it is too cold for one truly green (small worlds with small orbits), one nearly so if there is one.
		BodySpec first = drawn(pair.getFirst(), worldSeed, 0, HOME_DRAWS, List.of(body -> green(PlanetGenerator.planet(body, warmth, SystemTraits.HOME, rules)),
				body -> PlanetGenerator.kind(body, warmth) == PlanetType.TEMPERATE || PlanetGenerator.kind(body, warmth) == PlanetType.OCEAN));
		PlanetType kind = PlanetGenerator.kind(first, warmth);
		// If a desert, a real one, not a world between a desert and something greener.
		Predicate<BodySpec> another = body -> PlanetGenerator.kind(body, warmth) != kind;
		Predicate<BodySpec> plain = body -> PlanetGenerator.kind(body, warmth) != PlanetType.DESERT || PlanetGenerator.planet(body, warmth, SystemTraits.HOME, rules).dry();
		bodies.add(first);
		bodies.add(drawn(pair.getLast(), worldSeed, 1, HOME_DRAWS, List.of(another.and(plain), another)));
		return distance;
	}

	/**
	 * Adds a pair to another star's system (or another galaxy's first one), before its other planets, if it is one of those
	 * that have one ({@link #CHANCE}): somewhere it fits where the two are different kinds of world, or if there is nowhere
	 * like that, just where it fits.
	 *
	 * @param spread how near the star the system is crowded, as a share of home's distances
	 * @param luminosity how bright its star is, the sun's being 1, as its worlds feel it ({@link PlanetType#felt})
	 */
	static void add(List<BodySpec> bodies, BodySpec star, Set<String> names, long worldSeed, double scale, double orbits, double spread, double luminosity) {
		Random random = new Random(worldSeed ^ SALT);

		if (random.nextDouble() >= CHANCE) {
			return;
		}

		String[] called = SystemGenerator.twinNames(random, names);
		int drawn = random.nextInt(SIZES.length);
		List<BodySpec> alike = List.of();

		for (int attempt = 0; attempt < TRIES; attempt++) {
			int[] sizes = SIZES[(drawn + attempt * SIZES.length / TRIES) % SIZES.length];
			// Evenly by ratio of distance, as other planets are.
			double distance = SystemGenerator.INNERMOST * Math.pow(SystemGenerator.OUTERMOST / SystemGenerator.INNERMOST, random.nextDouble()) * spread * scale * orbits;
			List<BodySpec> pair = pair(bodies, star, round(star, distance, random.nextDouble() * MOST_ECCENTRICITY, random), sizes, called, scale, orbits, random);

			if (pair == null) {
				continue;
			}

			double warmth = PlanetType.warmth(pair.getFirst(), luminosity);
			BodySpec first = drawn(pair.getFirst(), worldSeed, 0, DRAWS, List.of(body -> PlanetGenerator.kind(body, warmth) != PlanetType.GAS_GIANT));
			PlanetType kind = PlanetGenerator.kind(first, warmth);
			BodySpec second = drawn(pair.getLast(), worldSeed, 1, DRAWS, List.of(body -> PlanetGenerator.kind(body, warmth) != kind));

			if (kind == PlanetType.GAS_GIANT || PlanetGenerator.kind(second, warmth) == PlanetType.GAS_GIANT) {
				continue;
			}

			if (PlanetGenerator.kind(second, warmth) != kind) {
				bodies.add(first);
				bodies.add(second);
				return;
			}

			if (alike.isEmpty()) {
				alike = List.of(first, second);
			}
		}

		bodies.addAll(alike);
	}

	/** An orbit for a pair's middle, this far from the star. */
	private static Orbit round(BodySpec star, double distance, double eccentricity, Random random) {
		return new Orbit(star.index(), distance, eccentricity, random.nextDouble() * MOST_INCLINATION, random.nextDouble() * 2 * Math.PI, random.nextDouble() * 2 * Math.PI,
				random.nextDouble() * 2 * Math.PI);
	}

	/**
	 * A pair of these sizes whose middle goes round the star on this orbit, as the system's next two bodies, still without
	 * seeds; or null if there is no room for it there.
	 */
	private static @Nullable List<BodySpec> pair(List<BodySpec> bodies, BodySpec star, Orbit round, int[] sizes, String[] names, double scale, double orbits, Random random) {
		int first = bodies.size(), second = first + 1, big = WorldScale.halfWidth(sizes[0], scale), small = WorldScale.halfWidth(sizes[1], scale);
		double firstMu = mu(sizes[0], scale), secondMu = mu(sizes[1], scale), clearance = SystemGenerator.CLEARANCE * scale;
		Measures m = Measures.of(sizes, scale);
		Orbit path = new Orbit(first, m.apart(), 0, TILT, random.nextDouble() * 2 * Math.PI, 0, random.nextDouble() * 2 * Math.PI);

		// The space each planet has in the world, and the star's space round them all, are as big as they were before there were pairs.
		if (m.firstReach() > SystemGenerator.largestRegion(scale, orbits)
				|| round.apoapsis() + m.swing() + m.firstReach() + clearance > SystemGenerator.reach(scale, orbits)) {
			return null;
		}

		BodySpec one = new BodySpec(first, names[0], big, 0, Math.max(4, big / 7), BodySpec.Kind.PLANET, round, scale, m.firstReach(), firstMu,
				SystemGenerator.facing(path, firstMu + secondMu, NEAR, false), orbits).withTwin(second);
		BodySpec other = new BodySpec(second, names[1], small, 0, Math.max(4, small / 7), BodySpec.Kind.PLANET, path, scale, m.secondReach(), secondMu,
				SystemGenerator.facing(path, firstMu + secondMu, NEAR, true), orbits).withTwin(first);
		List<BodySpec> with = new ArrayList<>(bodies);
		with.add(one);
		return SystemGenerator.fits(bodies, one, m.swing()) && SystemGenerator.fits(with, other) ? List.of(one, other) : null;
	}

	/**
	 * The planet with the first of its seeds that makes it what is wanted; if none of this many does, what is wanted next; and
	 * if nothing wanted can be had, the last of them.
	 */
	private static BodySpec drawn(BodySpec planet, long worldSeed, int which, int draws, List<Predicate<BodySpec>> wanted) {
		BodySpec seeded = planet;

		for (Predicate<BodySpec> wish : wanted) {
			for (int draw = 0; draw < draws; draw++) {
				seeded = planet.withSeed(SystemGenerator.bodySeed(worldSeed, SEEDS + 2 * draw + which));

				if (wish.test(seeded)) {
					return seeded;
				}
			}
		}

		return seeded;
	}

	/** Whether a world has seas and plenty of life under a sky that can be breathed: an ocean world, or one like Cradle. */
	static boolean green(PlanetTraits world) {
		return (world.type() == PlanetType.TEMPERATE || world.type() == PlanetType.OCEAN) && world.air() == PlanetType.Air.BREATHABLE
				&& PlanetGenerator.greenery(world.life(), world.dryness(), world.ice()) >= PlanetGenerator.GREEN_ENOUGH;
	}

	private static double mu(int size, double scale) {
		return GravityField.usualMu(BodySpec.Kind.PLANET, WorldScale.halfWidth(size, scale), scale);
	}

	/**
	 * How far a planet strays from its orbit round the star: the first of a pair circles the middle the two share, which is
	 * what follows that orbit. 0 for every other body.
	 */
	static double swing(List<BodySpec> bodies, BodySpec body) {
		if (!body.isTwin() || body.isSecondTwin() || body.twin() >= bodies.size()) {
			return 0;
		}

		BodySpec second = bodies.get(body.twin());
		return second.orbit().semiMajorAxis() * second.mu() / (body.mu() + second.mu());
	}
}
