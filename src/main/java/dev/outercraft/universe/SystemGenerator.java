package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.GalaxyShape;
import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.GravityField;
import dev.outercraft.worldgen.Stations;

/**
 * Builds a star system from a seed and the world's size: the star, its planets and their moons, with
 * their sizes, orbits and days.
 *
 * <p>The home system is the same in its first three bodies in every world, so that new players always
 * start in the same, tested situation: the home planet Cradle (index 0), its moon Pebble (index 1) and
 * the star Lantern (index 2) that Cradle circles. Everything after that is generated: four to seven more
 * planets (as many as fit, about five on average), each with up to three moons, placed wherever they fit. Their terrain differs per world
 * anyway, through each body's terrain seed. One of those planets is a pair of twins, next out from Cradle (Phase 9, {@link TwinPlanets}).
 * Systems round other stars (Phase 7) come from the same rules with their own seeds.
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

	/**
	 * Generation rules, saved with each world so that it keeps the planets it was made with. The original rules
	 * (worlds made before 2026-12-03): a planet with no room in the 12 orbits it tries is dropped, and regions of
	 * influence are their usual size at any orbit size.
	 */
	public static final int RULES_ORIGINAL = 0;
	/**
	 * Since 2026-12-03: a planet with no room is tried again smaller (each smaller size, then with the smallest
	 * moons, then with one moon fewer at a time) rather than dropped, and below 1x orbits regions of influence shrink
	 * with the orbits (to half at 0.5x), so small orbit sizes keep about as many planets and moons as 1x
	 * (measured over 300 seeds at 1.5x worlds: 0.5x went from 4.7 planets and 4.0 moons to 6.1 and 6.0).
	 */
	public static final int RULES_SHRINK = 1;
	/**
	 * Phase 8 (worlds made from 2026-12-17), with {@link #RULES_SHRINK}'s: worlds made procedurally, their traits from
	 * their warmth, size, star and place in the galaxy ({@link PlanetGenerator}, {@link SystemTraits}) rather than one of
	 * ten fixed types, except Cradle and Pebble, which keep theirs; and their ground shaped by terrain recipes (Cradle's
	 * by the game's own, in 3D: {@link dev.outercraft.worldgen.TerrainRecipe}).
	 */
	public static final int RULES_TRAITS = 2;
	/**
	 * Since 2026-12-21, with {@link #RULES_TRAITS}'s: a world's air follows its plant life (one green enough to be
	 * terraformed already breathes as Cradle does, and one whose air is thin has little growing on it, see
	 * {@link PlanetGenerator#planet(BodySpec, double, SystemTraits, int)}).
	 */
	public static final int RULES_LIFE_SETS_AIR = 3;
	/**
	 * Phase 9 (worlds made from 2026-12-22), with {@link #RULES_LIFE_SETS_AIR}'s: twin planets, a pair in the home system and
	 * in about one other in five ({@link TwinPlanets}).
	 */
	public static final int RULES_TWINS = 4;
	/**
	 * Since 2026-12-23, with {@link #RULES_TWINS}'s: worlds and systems that are less alike. Each system is laid out by a plan of
	 * its own, by its star ({@link SystemPlan}); dim stars' worlds are warmer than they were, very bright ones' cooler, so
	 * most systems have worlds of several kinds ({@link PlanetType#felt}); and worlds of one kind differ in their land, its
	 * shapes and its colors ({@link dev.outercraft.worldgen.TerrainRecipe.Variety}, {@link dev.outercraft.worldgen.Landforms},
	 * {@link dev.outercraft.worldgen.WorldLook}), and moons in what they are made of.
	 */
	public static final int RULES_VARIED = 5;
	/**
	 * Since 2026-12-24, with {@link #RULES_VARIED}'s: a frozen world's bare ground lies in patches, and its crags and cliffs show
	 * layers ({@link dev.outercraft.worldgen.FrostGround}); before, both were speckled.
	 */
	public static final int RULES_LAYERED = 6;
	/** The rules new worlds are made with. */
	public static final int RULES_CURRENT = RULES_LAYERED;

	private SystemGenerator() {
	}

	/** The home system of a world of the original size. */
	public static List<BodySpec> generate(long worldSeed) {
		return generate(worldSeed, 1);
	}

	/** The home system of a world of a given size ({@link WorldScale}). */
	public static List<BodySpec> generate(long worldSeed, double scale) {
		return generate(worldSeed, scale, WorldScale.ORBITS_DEFAULT);
	}

	/**
	 * The home system of a world of a given size and orbit size ({@link WorldScale#ORBITS_DEFAULT}): the
	 * planets' orbits and the home moon's that much nearer or farther, the star's pull to match.
	 */
	public static List<BodySpec> generate(long worldSeed, double scale, double orbits) {
		return generate(worldSeed, scale, orbits, RULES_ORIGINAL);
	}

	/**
	 * {@link #generate(long, double, double)} by a given set of generation rules ({@link #RULES_CURRENT}). Without them
	 * (tests and tools): the original rules, which they have always had; a world always says which are its own.
	 */
	public static List<BodySpec> generate(long worldSeed, double scale, double orbits, int rules) {
		return generate(worldSeed, scale, orbits, rules, 0);
	}

	/** {@link #generate(long, double, double, int)} for galaxy {@code galaxy} of the world: only home's always has twin planets. */
	private static List<BodySpec> generate(long worldSeed, double scale, double orbits, int rules, int galaxy) {
		boolean shrink = rules >= RULES_SHRINK;
		// How big regions of influence are, as a share of the usual: smaller below 1x orbits, under the newer rules.
		double regions = shrink ? Math.min(1, Math.max(orbits, 0.5)) : 1;
		Random random = new Random(worldSeed ^ 0x5DEECE66DL);
		List<BodySpec> bodies = new ArrayList<>();
		Set<String> names = new HashSet<>(Set.of("cradle", "pebble", "lantern"));
		int home = WorldScale.halfWidth(HOME_HALF_WIDTH, scale), moon = WorldScale.halfWidth(HOME_MOON_HALF_WIDTH, scale);
		double clearance = CLEARANCE * scale;
		BodySpec star = new BodySpec(STAR, "Lantern", WorldScale.halfWidth(STAR_HALF_WIDTH, scale), bodySeed(worldSeed, STAR), 0, BodySpec.Kind.STAR, null, scale,
				Double.POSITIVE_INFINITY, GravityField.starMu(scale, orbits), new Spin(2 * Math.PI / (STAR_TURN * WorldScale.speed(scale)), 0), orbits);
		double homeAngle = random.nextDouble() * 2 * Math.PI;
		Orbit homeOrbit = new Orbit(STAR, GravityField.HOME_ORBIT_RADIUS * scale * orbits, 0.01, 0, 0, 0, homeAngle);
		double homeMu = GravityField.usualMu(BodySpec.Kind.PLANET, home, scale);

		// Pebble is as far out as it is at 1x, times the world's size and orbit size; but every sky keeps some height
		// whatever the size, so in small worlds Pebble moves out until its region clears Cradle's sky,
		// and Cradle's region grows to hold it.
		double moonReach = BodySpec.usualInfluence(BodySpec.Kind.MOON, moon) * regions;
		double moonDistance = Math.max(PEBBLE_DISTANCE * scale * orbits, (BodySpec.ceilingRadius(home) + clearance + moonReach) / (1 - PEBBLE_ECCENTRICITY) + 1);
		double homeReach = Math.max(BodySpec.usualInfluence(BodySpec.Kind.PLANET, home) * regions, moonDistance * (1 + PEBBLE_ECCENTRICITY) + moonReach + clearance + 1);
		Orbit moonOrbit = new Orbit(HOME, moonDistance, PEBBLE_ECCENTRICITY, 0.05, random.nextDouble() * 2 * Math.PI, random.nextDouble() * 2 * Math.PI,
				random.nextDouble() * 2 * Math.PI);
		double moonMu = GravityField.usualMu(BodySpec.Kind.MOON, moon, scale);

		bodies.add(new BodySpec(HOME, "Cradle", home, bodySeed(worldSeed, HOME), amplitude(20, scale, home), BodySpec.Kind.PLANET, homeOrbit, scale, homeReach,
				homeMu, Spin.forDay(HOME_DAY_TICKS, meanMotion(homeOrbit, star.mu()), random.nextDouble() * 2 * Math.PI), orbits));
		// Cradle shows Pebble's top face, so whoever lands there first sees Cradle hanging in its sky.
		bodies.add(new BodySpec(HOME_MOON, "Pebble", moon, bodySeed(worldSeed, HOME_MOON), amplitude(6, scale, moon), BodySpec.Kind.MOON, moonOrbit, scale,
				moonReach, moonMu, locked(moonOrbit, homeMu, CubeFace.POS_Y), orbits));
		bodies.add(star);

		int wanted = MIN_PLANETS + random.nextInt(MAX_PLANETS - MIN_PLANETS + 1);
		// Twin planets before the others, which then fit in round them; at home nothing comes between Cradle and them.
		double reserved = 0;

		if (rules >= RULES_TWINS && galaxy == 0) {
			reserved = TwinPlanets.addHome(bodies, star, names, worldSeed, scale, orbits, rules);
		} else if (rules >= RULES_TWINS) {
			TwinPlanets.add(bodies, star, names, worldSeed, scale, orbits, 1, 1);
		}

		if (rules >= RULES_VARIED) {
			SystemPlan.home(wanted).fill(new SystemPlan.Room(bodies, star, names, worldSeed, scale, orbits, 1, 1), random, reserved);
			long seedOfGalaxy = Galaxy.seedFor(star.seed());
			return bodies.stream().map(b -> b.inGalaxy(seedOfGalaxy)).toList();
		}

		// Each candidate draws everything it needs from its own sequence, so one that does not fit
		// does not change the ones after it.
		for (int candidate = 0; candidate < wanted + 12 && countPlanets(bodies) - 1 < wanted; candidate++) {
			if (shrink) {
				addPlanetShrinking(bodies, star, new Random(random.nextLong()), names, worldSeed, scale, orbits, regions, INNERMOST, OUTERMOST, reserved);
			} else {
				addPlanet(bodies, star, new Random(random.nextLong()), names, worldSeed, scale, orbits);
			}
		}

		// Every body knows its galaxy, from its star's seed (Phase 7c.3): where its star's space is between the stars.
		long galaxySeed = Galaxy.seedFor(star.seed());
		return bodies.stream().map(b -> b.inGalaxy(galaxySeed)).toList();
	}

	/** A whole system: its bodies, and its asteroid belt with the clusters of rock it is made of. */
	public record Generated(List<BodySpec> bodies, List<Belt> belts, List<OrbitingPlot> plots) {
	}

	/** Fewest and most clusters of rock in a belt. */
	static final int FEWEST_CLUSTERS = 12, MOST_CLUSTERS = 24;

	/** At most this many lanes of clusters side by side. */
	static final int MOST_LANES = 3;

	/** How far a cluster may sit from even spacing round its lane, as a share of half the spacing. */
	private static final double CLUSTER_JITTER = 0.3;

	private static final long BELT_SALT = 0x6265_6C74_6265_6C74L;

	/**
	 * The home system of a world: {@link #generate(long, double)}'s bodies, exactly as they are, and an
	 * asteroid belt round the star in a gap between two planets' orbits. The belt draws from a random
	 * sequence of its own, so adding it changed nothing else.
	 */
	public static Generated system(long worldSeed, double scale) {
		return system(worldSeed, scale, WorldScale.ORBITS_DEFAULT);
	}

	/** {@link #system(long, double)} with an orbit size ({@link WorldScale#ORBITS_DEFAULT}). */
	public static Generated system(long worldSeed, double scale, double orbits) {
		return system(worldSeed, scale, orbits, RULES_ORIGINAL);
	}

	/** {@link #system(long, double, double)} by a given set of generation rules ({@link #RULES_CURRENT}). */
	public static Generated system(long worldSeed, double scale, double orbits, int rules) {
		return system(worldSeed, scale, orbits, rules, 0);
	}

	/**
	 * {@link #system(long, double, double, int)} for galaxy {@code galaxy} of the world (Phase 7f): its arrival system,
	 * made as home's is, from its own seed: a living world like Cradle (where its End's exit portal brings one) and a
	 * moon like Pebble (with the frame back to its End in its core), but with names of their own.
	 */
	public static Generated system(long worldSeed, double scale, double orbits, int rules, int galaxy) {
		List<BodySpec> bodies = generate(worldSeed, scale, orbits, rules, galaxy);

		if (galaxy != 0) {
			Random random = new Random(worldSeed ^ 0x6172726976616CL * (galaxy + 1));
			Set<String> taken = new HashSet<>();
			bodies.forEach(body -> taken.add(body.name().toLowerCase(Locale.ROOT)));
			bodies = new ArrayList<>(bodies);

			for (int index : new int[] {STAR, HOME, HOME_MOON}) {
				bodies.set(index, bodies.get(index).named(name(random, taken)));
			}

			bodies = List.copyOf(bodies);
		}

		return withBelts(bodies, bodies.get(STAR), worldSeed, scale, orbits, INNERMOST, HOME, 1);
	}

	private static final long OTHER_SALT = 0x6F74_6865_7253_7973L;

	/** Half-width at 1x of a star as big as the sun (Lantern's), and of the smallest and biggest other stars. */
	private static final int SUN_HALF_WIDTH = STAR_HALF_WIDTH, SMALLEST_STAR = 32, BIGGEST_STAR = 432;

	/** How much nearer a dim star its planets may crowd than home's: down to this share of home's distances. */
	static final double CLOSEST_SPREAD = 0.375;

	/**
	 * The system round another star of the galaxy (Phase 7b), by the same rules as home's but from a seed of its own
	 * and its star's kind: the star as big as the catalog's (between {@value #SMALLEST_STAR} and {@value #BIGGEST_STAR}
	 * blocks to a face at 1x, the sun's being Lantern's {@value #STAR_HALF_WIDTH}) and pulling by its mass; its planets
	 * nearer in round a dim star, by the square root of its light down to {@value #CLOSEST_SPREAD} of home's distances,
	 * and as far out as home's round a bright one, so every system fits the same room; their kinds by its light
	 * ({@link PlanetType#warmth(BodySpec, double)}). The star is the first body; the most temperate planet is where
	 * arrivals come ({@link #arrival}) and always has a station, as Cradle does.
	 *
	 * @param number the system's number in the galaxy's catalog (not 0, home's)
	 * @param catalog its star in the catalog
	 * @param galaxySeed the galaxy's seed, for the star's name
	 * @param rules the world's generation rules ({@link #RULES_CURRENT}): from {@link #RULES_TWINS} on some have twin planets;
	 *     before, all made them alike
	 */
	public static Generated otherSystem(long worldSeed, int number, Galaxy.StarSystem catalog, double scale, double orbits, long galaxySeed, int rules) {
		return otherSystem(worldSeed, number, catalog, scale, orbits, galaxySeed, rules, SystemTraits.of(catalog, GalaxyShape.HOME));
	}

	/**
	 * {@link #otherSystem(long, int, Galaxy.StarSystem, double, double, long, int)} in a galaxy of its own shape.
	 *
	 * @param traits what its star gives it (since {@link #RULES_VARIED} how it is laid out, {@link SystemPlan})
	 */
	public static Generated otherSystem(long worldSeed, int number, Galaxy.StarSystem catalog, double scale, double orbits, long galaxySeed, int rules, SystemTraits traits) {
		long seed = bodySeed(worldSeed ^ OTHER_SALT, number);
		double regions = Math.min(1, Math.max(orbits, 0.5));
		Random random = new Random(seed ^ 0x5DEECE66DL);
		List<BodySpec> bodies = new ArrayList<>();
		String starName = Galaxy.of(galaxySeed, scale, orbits).name(number);
		Set<String> names = new HashSet<>(Set.of("cradle", "pebble", "lantern", starName.toLowerCase(Locale.ROOT)));
		int base = (int) Math.clamp(16 * Math.round(SUN_HALF_WIDTH / 16.0 * catalog.radius()), SMALLEST_STAR, BIGGEST_STAR);
		BodySpec star = new BodySpec(PlotLayout.OTHER_STAR, starName, WorldScale.halfWidth(base, scale), bodySeed(seed, PlotLayout.OTHER_STAR), 0,
				BodySpec.Kind.STAR, null, scale, Double.POSITIVE_INFINITY, GravityField.starMu(scale, orbits) * catalog.mass(),
				new Spin(2 * Math.PI / (STAR_TURN * WorldScale.speed(scale)), 0), orbits);
		bodies.add(star);
		double spread = Math.clamp(Math.sqrt(catalog.luminosity()), CLOSEST_SPREAD, 1);
		int wanted = MIN_PLANETS + random.nextInt(MAX_PLANETS - MIN_PLANETS + 1), belts = 1;
		double light = PlanetType.felt(catalog.luminosity(), rules);

		if (rules >= RULES_TWINS) {
			TwinPlanets.add(bodies, star, names, seed, scale, orbits, spread, light);
		}

		if (rules >= RULES_VARIED) {
			SystemPlan plan = SystemPlan.of(traits, random);
			plan.fill(new SystemPlan.Room(bodies, star, names, seed, scale, orbits, light, spread), random, 0);
			belts = plan.belts();
		} else {
			for (int candidate = 0; candidate < wanted + 12 && countPlanets(bodies) < wanted; candidate++) {
				addPlanetShrinking(bodies, star, new Random(random.nextLong()), names, seed, scale, orbits, regions, INNERMOST * spread, OUTERMOST * spread, 0);
			}
		}

		List<BodySpec> placed = List.copyOf(bodies);
		Generated system = catalogNames(withBelts(placed, star, seed, scale, orbits, INNERMOST * spread, arrivalIndex(placed, light), belts), star);
		return new Generated(system.bodies().stream().map(b -> b.inSystem(number).inGalaxy(galaxySeed)).toList(), system.belts(),
				system.plots().stream().map(p -> p.inSystem(number)).toList());
	}

	/**
	 * Another system's bodies named as astronomers name stars' planets (asked for on 2026-12-14): its planets after
	 * its star's catalog name, b, c, d and on outward from it ({@code OC-17-b}); a planet's moons after it, outward
	 * from it ({@code OC-17-b-1}); twin planets, being one planet on their way round the star, by one letter and A and B, as
	 * the two stars of a double star are ({@code OC-17-bA}); its belt {@code OC-17-Belt}, with its clusters numbered after it
	 * as before, and stations and satellites after their planets. (Their names drawn as before are only replaced, so nothing else
	 * about the system changes.)
	 */
	private static Generated catalogNames(Generated system, BodySpec star) {
		Map<String, String> renamed = new HashMap<>();
		List<BodySpec> planets = system.bodies().stream().filter(b -> b.orbit() != null && b.orbit().parent() == star.index())
				.sorted(Comparator.comparingDouble(b -> b.orbit().semiMajorAxis())).toList();

		for (int i = 0; i < planets.size(); i++) {
			BodySpec planet = planets.get(i);
			String name = star.name() + "-" + (char) ('b' + Math.min(i, 24));
			renamed.put(planet.name(), planet.isTwin() ? name + "A" : name);

			if (planet.isTwin()) {
				renamed.put(system.bodies().get(planet.twin()).name(), name + "B");
			}

			List<BodySpec> moons = system.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.MOON && b.orbit().parent() == planet.index())
					.sorted(Comparator.comparingDouble(b -> b.orbit().semiMajorAxis())).toList();

			for (int k = 0; k < moons.size(); k++) {
				renamed.put(moons.get(k).name(), name + "-" + (k + 1));
			}
		}

		for (Belt belt : system.belts()) {
			renamed.put(belt.name(), star.name() + (system.belts().size() > 1 ? "-Belt-" + (system.belts().indexOf(belt) + 1) : "-Belt"));
		}

		List<BodySpec> bodies = system.bodies().stream().map(b -> renamed.containsKey(b.name()) ? b.named(renamed.get(b.name())) : b).toList();
		List<Belt> belts = system.belts().stream().map(b -> new Belt(renamed.get(b.name()), b.parent(), b.radius(), b.halfWidth(), b.lanes(), b.seed())).toList();
		List<OrbitingPlot> plots = system.plots().stream().map(p -> {
			// After its planet or its belt: the old name's start replaced.
			String best = null;

			for (String old : renamed.keySet()) {
				if (p.name().startsWith(old + "-") && (best == null || old.length() > best.length())) {
					best = old;
				}
			}

			return best == null ? p : p.named(renamed.get(best) + p.name().substring(best.length()));
		}).toList();
		return new Generated(bodies, belts, plots);
	}

	/** Where arrivals in a system come: Cradle at home; elsewhere its most temperate planet, or its star if it has none. */
	public static int arrival(Universe system) {
		return system.isHome() ? HOME : arrivalIndex(system.bodies(), system.light());
	}

	/** The planet whose warmth is nearest Cradle's, round a star this bright (of twins, the first); the star's place if there are none. */
	private static int arrivalIndex(List<BodySpec> bodies, double luminosity) {
		int best = PlotLayout.OTHER_STAR;
		double nearest = Double.POSITIVE_INFINITY;

		for (BodySpec body : bodies) {
			if (body.kind() == BodySpec.Kind.PLANET && body.orbit() != null && !body.isSecondTwin()) {
				double off = Math.abs(Math.log(PlanetType.warmth(body, luminosity)));

				if (off < nearest) {
					nearest = off;
					best = body.index();
				}
			}
		}

		return best;
	}

	/**
	 * A system's bodies with asteroid belts round its star, each in a gap between two planets' orbits, and satellites and
	 * stations round its planets.
	 *
	 * @param innermost the nearest a belt may be to the star, at 1x
	 * @param always the planet that always has a station (Cradle at home)
	 * @param count how many belts, one before {@link #RULES_VARIED}: fewer if there is no gap left for one
	 */
	private static Generated withBelts(List<BodySpec> bodies, BodySpec star, long worldSeed, double scale, double orbits, double innermost, int always, int count) {
		Random random = new Random(worldSeed ^ BELT_SALT);
		// The rings round the star that its planets' regions sweep, kept clear.
		List<double[]> zones = new ArrayList<>();
		double clearance = CLEARANCE * scale;

		for (BodySpec body : bodies) {
			if (body.orbit() != null && body.orbit().parent() == star.index()) {
				double influence = Universe.influenceRadius(body) + TwinPlanets.swing(bodies, body);
				zones.add(new double[] {body.orbit().periapsis() - influence - clearance, body.orbit().apoapsis() + influence + clearance});
			}
		}

		Set<String> names = new HashSet<>();
		bodies.forEach(b -> names.add(b.name().toLowerCase(Locale.ROOT)));
		List<Belt> belts = new ArrayList<>();
		List<OrbitingPlot> plots = new ArrayList<>();

		for (int k = 0; k < count; k++) {
			Belt belt = addBelt(star, zones, names, plots, random, worldSeed, scale, orbits, innermost, k, count);

			if (belt == null) {
				break;
			}

			belts.add(belt);
			zones.add(new double[] {belt.radius() - belt.halfWidth() - clearance, belt.radius() + belt.halfWidth() + clearance});
		}

		addStations(bodies, plots, new Random(worldSeed ^ STATION_SALT), worldSeed, scale, always);
		return new Generated(bodies, List.copyOf(belts), List.copyOf(plots));
	}

	/** One belt, its clusters added to {@code plots}: the {@code which}th of {@code count}; null if there is no gap for one more. */
	private static @Nullable Belt addBelt(BodySpec star, List<double[]> zones, Set<String> names, List<OrbitingPlot> plots, Random random, long worldSeed, double scale,
			double orbits, double innermost, int which, int count) {
		double clearance = CLEARANCE * scale;
		int reach = OrbitingPlot.reachFor(scale);
		double spacing = 2 * reach + clearance;
		zones.sort((a, b) -> Double.compare(a[0], b[0]));
		// (Merged where they touch.)
		List<double[]> merged = new ArrayList<>();

		for (double[] zone : zones) {
			if (!merged.isEmpty() && zone[0] <= merged.getLast()[1]) {
				merged.getLast()[1] = Math.max(merged.getLast()[1], zone[1]);
			} else {
				merged.add(zone.clone());
			}
		}

		// A gap with a planet either side, wide enough for one lane at least; wider ones more likely.
		double inner = Math.max(3 * star.scorchRadius(), innermost * scale * orbits), least = 2 * reach + 2 * clearance;
		List<double[]> gaps = new ArrayList<>();
		double total = 0;

		for (int i = 0; i + 1 < merged.size(); i++) {
			double from = Math.max(merged.get(i)[1], inner), to = merged.get(i + 1)[0];

			if (to - from >= least) {
				gaps.add(new double[] {from, to});
				total += to - from;
			}
		}

		double[] gap = null;
		double roll = random.nextDouble() * total;

		for (double[] g : gaps) {
			roll -= g[1] - g[0];

			if (roll < 0 || g == gaps.getLast()) {
				gap = g;
				break;
			}
		}

		if (gap == null && which > 0) {
			return null;
		}

		if (gap == null) {
			// Nowhere between planets: just outside the outermost, which space always has room for.
			double from = merged.isEmpty() ? inner : Math.max(inner, merged.getLast()[1]);
			gap = new double[] {from, from + least + (MOST_LANES - 1) * spacing};
		}

		int lanes = (int) Math.clamp(Math.floor((gap[1] - gap[0] - least) / spacing) + 1, 1, count > 1 ? 2 : MOST_LANES);
		double middle = (gap[0] + gap[1]) / 2;
		String beltName = name(random, names);
		Belt belt = new Belt(beltName, star.index(), middle, (lanes - 1) * spacing / 2 + reach, lanes, bodySeed(worldSeed, 9_999 - which));

		// Clusters spread round each lane, all on the lane's one circular orbit, so they never meet. (Where there are several belts,
		// fewer in each: a system has room for so many.)
		int clusters = FEWEST_CLUSTERS + random.nextInt(MOST_CLUSTERS - FEWEST_CLUSTERS + 1);
		clusters = count > 1 ? Math.max(6, clusters / count) : clusters;
		int first = plots.size();

		for (int lane = 0; lane < lanes; lane++) {
			double radius = middle + (lane - (lanes - 1) / 2.0) * spacing;
			int inLane = clusters / lanes + (lane < clusters % lanes ? 1 : 0);

			// Fewer if there is not room round a small lane for them all.
			while (inLane > 1 && 2 * radius * Math.sin(Math.PI / inLane) < spacing) {
				inLane--;
			}

			double start = random.nextDouble() * 2 * Math.PI, step = 2 * Math.PI / inLane;
			double[] phases = new double[inLane];

			for (int k = 0; k < inLane; k++) {
				phases[k] = start + k * step + (random.nextDouble() * 2 - 1) * CLUSTER_JITTER * step / 2;
			}

			for (int k = 0; k < inLane; k++) {
				double apart = phases[(k + 1) % inLane] + (k + 1 == inLane ? 2 * Math.PI : 0) - phases[k];

				if (inLane > 1 && 2 * radius * Math.sin(apart / 2) < spacing) {
					// Too close after the jitter: evenly spaced instead.
					for (int j = 0; j < inLane; j++) {
						phases[j] = start + j * step;
					}

					break;
				}
			}

			for (int k = 0; k < inLane; k++) {
				int index = plots.size();
				Orbit orbit = new Orbit(star.index(), radius, 0, 0, 0, 0, phases[k] - 2 * Math.PI * Math.floor(phases[k] / (2 * Math.PI)));
				plots.add(new OrbitingPlot(index, beltName + "-" + (index - first + 1), OrbitingPlot.Kind.ASTEROIDS, orbit, reach, bodySeed(worldSeed, 10_000 + index), scale));
			}
		}

		return belt;
	}

	private static final long STATION_SALT = 0x7374_6174_696F_6E73L;

	/** Most satellites round a planet; Cradle always has a space station, other planets one by {@link #STATION_CHANCE}. */
	static final int MOST_SATELLITES = 3;
	static final double STATION_CHANCE = 0.4;

	/**
	 * Satellites and space stations round the planets (asked for on 2026-12-01; see
	 * {@link dev.outercraft.worldgen.Stations}): each on a circular orbit of its own in the planet's
	 * space, its reach clear of the planet's sky, of its moons' regions and of every other one round it,
	 * and inside the planet's region. They draw from a random sequence of their own, so adding them changed
	 * nothing else.
	 */
	private static void addStations(List<BodySpec> bodies, List<OrbitingPlot> plots, Random random, long worldSeed, double scale, int always) {
		double clearance = CLEARANCE * scale;

		for (BodySpec planet : bodies) {
			if (planet.kind() != BodySpec.Kind.PLANET) {
				continue;
			}

			boolean station = planet.index() == always || random.nextDouble() < STATION_CHANCE;
			int satellites = (planet.index() == always ? 2 : 0) + random.nextInt(MOST_SATELLITES - (planet.index() == always ? 1 : 0));
			List<double[]> taken = new ArrayList<>();

			// Its moons' rings, kept clear.
			for (BodySpec moon : bodies) {
				if (moon.orbit() != null && moon.orbit().parent() == planet.index()) {
					double influence = Universe.influenceRadius(moon);
					taken.add(new double[] {moon.orbit().periapsis() - influence, moon.orbit().apoapsis() + influence});
				}
			}

			for (int k = 0; k < satellites + (station ? 1 : 0) && plots.size() < OrbitingPlot.PER_SYSTEM; k++) {
				boolean isStation = station && k == 0;
				int reach = isStation ? Stations.STATION_REACH : Stations.SATELLITE_REACH;
				double lowest = planet.ceilingRadius() + clearance + reach, highest = Universe.influenceRadius(planet) - clearance - reach;
				// Stations and satellites keep low, where they are easy to reach: within a few skies' height.
				highest = Math.min(highest, lowest + 4 * planet.ceilingRadius());

				for (int attempt = 0; attempt < 12 && highest > lowest; attempt++) {
					double radius = lowest + random.nextDouble() * (highest - lowest);
					double from = radius - reach - clearance, to = radius + reach + clearance;

					if (taken.stream().anyMatch(t -> to > t[0] && from < t[1])) {
						continue;
					}

					taken.add(new double[] {from + clearance, to - clearance});
					int index = plots.size();
					Orbit orbit = new Orbit(planet.index(), radius, 0, random.nextDouble() * 0.4, random.nextDouble() * 2 * Math.PI, 0, random.nextDouble() * 2 * Math.PI);
					String name = planet.name() + (isStation ? "-Station" : "-Sat-" + (k + (station ? 0 : 1)));
					plots.add(new OrbitingPlot(index, name, isStation ? OrbitingPlot.Kind.STATION : OrbitingPlot.Kind.SATELLITE, orbit, reach,
							bodySeed(worldSeed, 20_000 + index), scale));
					break;
				}
			}
		}
	}

	/**
	 * Tries to add one generated planet with its moons: picks its size, day and moons, works out how
	 * far its region of influence must reach to hold them, then looks for an orbit where it fits.
	 */
	private static void addPlanet(List<BodySpec> bodies, BodySpec star, Random random, Set<String> names, long worldSeed, double scale, double orbits) {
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
			double distance = INNERMOST * Math.pow(OUTERMOST / INNERMOST, random.nextDouble()) * scale * orbits;
			Orbit orbit = new Orbit(STAR, distance, random.nextDouble() * MAX_PLANET_ECCENTRICITY, random.nextDouble() * 0.06, random.nextDouble() * 2 * Math.PI,
					random.nextDouble() * 2 * Math.PI, random.nextDouble() * 2 * Math.PI);
			BodySpec planet = new BodySpec(index, name, size, bodySeed(worldSeed, index), Math.max(4, size / 7), BodySpec.Kind.PLANET, orbit, scale, influence, mu,
					Spin.forDay(day, meanMotion(orbit, star.mu()), phase), orbits);

			if (!fits(bodies, planet)) {
				continue;
			}

			bodies.add(planet);

			for (int m = 0; m < moonOrbits.size(); m++) {
				int moonIndex = bodies.size(), moonSize = moonSizes.get(m);
				Orbit moonOrbit = moonOrbits.get(m);
				CubeFace near = CubeFace.ALL[random.nextInt(CubeFace.ALL.length)];
				BodySpec moon = new BodySpec(moonIndex, name(random, names), moonSize, bodySeed(worldSeed, moonIndex), Math.max(3, moonSize / 8), BodySpec.Kind.MOON,
						moonOrbit, scale, BodySpec.usualInfluence(BodySpec.Kind.MOON, moonSize),
						GravityField.usualMu(BodySpec.Kind.MOON, moonSize, scale), locked(moonOrbit, mu, near), orbits);

				if (fits(bodies, moon)) {
					bodies.add(moon);
				}
			}

			return;
		}
	}

	/**
	 * {@link #addPlanet} by the newer rules ({@link #RULES_SHRINK}): a planet with no room is tried again smaller
	 * before it is given up: each smaller size with the moons drawn, then the smallest size with the smallest moons,
	 * then with one moon fewer at a time. Its moons and its orbits each draw from a sequence of their own, so every
	 * try is drawn the same way. {@code regions} is how big regions of influence are, as a share of the usual;
	 * {@code reserved} how far out from Cradle no planet may come (0 for no such rule).
	 */
	private static void addPlanetShrinking(List<BodySpec> bodies, BodySpec star, Random random, Set<String> names, long worldSeed, double scale, double orbits,
			double regions, double innermost, double outermost, double reserved) {
		int index = bodies.size();
		int sizeIndex = random.nextInt(PLANET_SIZES.length);
		double day = SHORTEST_DAY * Math.pow(LONGEST_DAY / SHORTEST_DAY, random.nextDouble());
		double phase = random.nextDouble() * 2 * Math.PI;
		String name = name(random, names);
		int moonCount = pick(random, MOON_COUNT);
		long moonSeed = random.nextLong(), placeSeed = random.nextLong();

		// What to try, in order: {planet size, moons, whether the moons are the smallest}.
		List<int[]> tries = new ArrayList<>();
		tries.add(new int[] {sizeIndex, moonCount, 0});

		for (int smaller = sizeIndex - 1; smaller >= 0; smaller--) {
			tries.add(new int[] {smaller, moonCount, 0});
		}

		for (int moons = moonCount; moons >= 0; moons--) {
			tries.add(new int[] {0, moons, 1});
		}

		Random place = new Random(placeSeed);

		for (int[] attempt : tries) {
			int size = WorldScale.halfWidth(PLANET_SIZES[attempt[0]], scale);
			double mu = GravityField.usualMu(BodySpec.Kind.PLANET, size, scale);
			double ceiling = BodySpec.ceilingRadius(size), clearance = CLEARANCE * scale;
			Random moonsDrawn = new Random(moonSeed);

			// Moons, from the inside out: each clear of the planet's sky and of the moon inside it.
			List<Orbit> moonOrbits = new ArrayList<>();
			List<Integer> moonSizes = new ArrayList<>();
			double outerEdge = ceiling + clearance;

			for (int m = 0; m < attempt[1]; m++) {
				int drawn = moonsDrawn.nextInt(MOON_SIZES.length);
				int moonSize = WorldScale.halfWidth(MOON_SIZES[attempt[2] == 1 ? 0 : drawn], scale);
				double e = moonsDrawn.nextDouble() * MAX_MOON_ECCENTRICITY;
				double reach = BodySpec.usualInfluence(BodySpec.Kind.MOON, moonSize) * regions;
				double distance = (outerEdge + reach) / (1 - e) * (1 + 0.3 * moonsDrawn.nextDouble()) + 1;
				Orbit orbit = new Orbit(index, distance, e, moonsDrawn.nextDouble() * 0.1, moonsDrawn.nextDouble() * 2 * Math.PI,
						moonsDrawn.nextDouble() * 2 * Math.PI, moonsDrawn.nextDouble() * 2 * Math.PI);

				if (distance > MOON_REACH * ceiling) {
					break;
				}

				moonOrbits.add(orbit);
				moonSizes.add(moonSize);
				outerEdge = orbit.apoapsis() + reach + clearance;
			}

			double influence = Math.max(BodySpec.usualInfluence(BodySpec.Kind.PLANET, size) * regions, moonOrbits.isEmpty() ? 0 : outerEdge + 1);

			// Anywhere between the innermost and outermost orbits, evenly by ratio of distance; the first that fits.
			for (int orbitTry = 0; orbitTry < 12; orbitTry++) {
				double distance = innermost * Math.pow(outermost / innermost, place.nextDouble()) * scale * orbits;
				Orbit orbit = new Orbit(star.index(), distance, place.nextDouble() * MAX_PLANET_ECCENTRICITY, place.nextDouble() * 0.06, place.nextDouble() * 2 * Math.PI,
						place.nextDouble() * 2 * Math.PI, place.nextDouble() * 2 * Math.PI);
				BodySpec planet = new BodySpec(index, name, size, bodySeed(worldSeed, index), Math.max(4, size / 7), BodySpec.Kind.PLANET, orbit, scale, influence, mu,
						Spin.forDay(day, meanMotion(orbit, star.mu()), phase), orbits);

				if (!fits(bodies, planet) || distance < reserved && distance > bodies.get(HOME).orbit().semiMajorAxis()) {
					continue;
				}

				bodies.add(planet);

				for (int m = 0; m < moonOrbits.size(); m++) {
					int moonIndex = bodies.size(), moonSize = moonSizes.get(m);
					Orbit moonOrbit = moonOrbits.get(m);
					CubeFace near = CubeFace.ALL[moonsDrawn.nextInt(CubeFace.ALL.length)];
					BodySpec moon = new BodySpec(moonIndex, name(random, names), moonSize, bodySeed(worldSeed, moonIndex), Math.max(3, moonSize / 8), BodySpec.Kind.MOON,
							moonOrbit, scale, BodySpec.usualInfluence(BodySpec.Kind.MOON, moonSize) * regions,
							GravityField.usualMu(BodySpec.Kind.MOON, moonSize, scale), locked(moonOrbit, mu, near), orbits);

					if (fits(bodies, moon)) {
						bodies.add(moon);
					}
				}

				return;
			}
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
		return facing(orbit, parentMu, near, true);
	}

	/**
	 * The spin of either of two bodies locked face to face, one on this orbit round the other, pulled along it this hard:
	 * {@code inward} for the one on the orbit, whose {@code near} side is kept toward the one it goes round ({@link #locked});
	 * otherwise for that one, whose {@code near} side is kept toward what goes round it.
	 */
	static Spin facing(Orbit orbit, double mu, CubeFace near, boolean inward) {
		double rate = meanMotion(orbit, mu);
		// At closest approach the one on the orbit is exactly where an even turn puts it.
		double atPeriapsis = -orbit.meanAnomalyAtEpoch() / rate;
		Vector3d toOther = new Vector3d();
		orbit.stateAt(mu, atPeriapsis, toOther, null);

		if (inward) {
			toOther.negate();
		}

		double wanted = angleAboutAxis(toOther), facing = angleAboutAxis(new Vector3d(near.normalX(), near.normalY(), near.normalZ()));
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
		return reach(scale, WorldScale.ORBITS_DEFAULT);
	}

	/** {@link #reach(double)} with an orbit size ({@link WorldScale#ORBITS_DEFAULT}). */
	public static double reach(double scale, double orbits) {
		double farthest = Math.max(OUTERMOST * (1 + MAX_PLANET_ECCENTRICITY), GravityField.HOME_ORBIT_RADIUS * 1.01) * scale * orbits;
		return farthest + largestRegion(scale, orbits) + CLEARANCE * scale;
	}

	/**
	 * The biggest region of influence any planet can have in a world of this size and orbit size: the biggest planet
	 * with a moon as far out as moons go (Cradle's, with Pebble, is less). Other systems' planets and moons are no
	 * bigger, so their space plots are sized from it.
	 */
	public static double largestRegion(double scale, double orbits) {
		double ceiling = BodySpec.ceilingRadius(WorldScale.halfWidth(PLANET_SIZES[PLANET_SIZES.length - 1], scale));
		double moonReach = BodySpec.usualInfluence(BodySpec.Kind.MOON, WorldScale.halfWidth(MOON_SIZES[MOON_SIZES.length - 1], scale));
		return Math.max(6 * ceiling, MOON_REACH * ceiling * (1 + MAX_MOON_ECCENTRICITY) + moonReach + CLEARANCE * scale + 1);
	}

	/** How many planets a system has, twins counting as one. */
	private static int countPlanets(List<BodySpec> bodies) {
		return (int) bodies.stream().filter(b -> b.kind() == BodySpec.Kind.PLANET && !b.isSecondTwin()).count();
	}

	/** Whether a new body can join the system without its region of influence getting in anyone's way. */
	static boolean fits(List<BodySpec> bodies, BodySpec candidate) {
		return fits(bodies, candidate, 0);
	}

	/** {@link #fits(List, BodySpec)} for a body that strays this far from its orbit ({@link TwinPlanets#swing}). */
	static boolean fits(List<BodySpec> bodies, BodySpec candidate, double swing) {
		Orbit orbit = candidate.orbit();
		BodySpec parent = bodies.get(orbit.parent());
		double influence = Universe.influenceRadius(candidate) + swing;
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

			double otherInfluence = Universe.influenceRadius(other) + TwinPlanets.swing(bodies, other);
			boolean inside = orbit.apoapsis() + influence + clearance < other.orbit().periapsis() - otherInfluence;
			boolean outside = orbit.periapsis() - influence - clearance > other.orbit().apoapsis() + otherInfluence;

			if (!inside && !outside) {
				return false;
			}
		}

		return true;
	}

	/** The catalog other stars are named in: {@code OC-17}, the 17th star out from home. */
	public static final String CATALOG = "OC";

	/**
	 * Every star's name in a galaxy of this many, by its number: Lantern for home's, the others their catalog numbers
	 * ({@link #CATALOG}). (The galaxy's seed is kept for galaxies to come, Phase 7f, which may have catalogs of their own.)
	 */
	public static List<String> starNames(long galaxySeed, int count) {
		List<String> out = new ArrayList<>(count);
		out.add("Lantern");

		for (int i = 1; i < count; i++) {
			// A catalog number, as astronomers name most stars (asked for on 2026-12-14): nearer stars have smaller ones.
			out.add(CATALOG + "-" + i);
		}

		return List.copyOf(out);
	}

	static String name(Random random, Set<String> taken) {
		while (true) {
			String name = FIRST[random.nextInt(FIRST.length)] + LAST[random.nextInt(LAST.length)];

			if (taken.add(name.toLowerCase(Locale.ROOT))) {
				return name;
			}
		}
	}

	/** Two names alike, for a pair of twin planets: one beginning with two endings. */
	static String[] twinNames(Random random, Set<String> taken) {
		while (true) {
			String beginning = FIRST[random.nextInt(FIRST.length)];
			String one = beginning + LAST[random.nextInt(LAST.length)], other = beginning + LAST[random.nextInt(LAST.length)];
			Set<String> both = new HashSet<>(List.of(one.toLowerCase(Locale.ROOT)));

			if (both.add(other.toLowerCase(Locale.ROOT)) && both.stream().noneMatch(taken::contains)) {
				taken.addAll(both);
				return new String[] {one, other};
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
