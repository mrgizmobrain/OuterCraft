package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.WorldMemory;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.GalaxyShape;
import dev.outercraft.physics.GravityField;
import dev.outercraft.worldgen.StarGround;
import dev.outercraft.worldgen.TerrainRecipe;
import dev.outercraft.worldgen.WorldLook;

/**
 * One star system of a world: its star, planets, moons and what else orbits, and where each one is at any moment.
 *
 * <p>A world has a galaxy of them ({@link dev.outercraft.galaxy.Galaxy}): the home system, number 0, where new
 * players start, and one round every other star in the catalog, numbered as the catalog numbers its stars. Each
 * comes from the world seed ({@link SystemGenerator}). The server builds the home system when the world loads and
 * the others the first time anything asks for them ({@link #system(int)}); clients are sent the home system and
 * each other one as they arrive in it (never the seed).
 *
 * <p>Asked about a body or orbiting plot of another system, a system answers as that one would, so code holding
 * any body can ask any system about it.
 *
 * <p>Bodies turn ({@link Spin}), but the space round each of them does not: every body's space has
 * the same fixed axes. A body's position is therefore all that differs between its space and its
 * parent's, which keeps moving from one body's region to another a matter of adding a position and a
 * velocity. Only going down to a body's ground, which turns with it, needs its turn as well.
 */
public final class Universe {
	private record Key(long seed, double scale, double orbits, int rules, int galaxy) {
	}

	private static final Map<Key, Universe> CACHE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	/** The universe this game is playing in: set by the server when the world loads, and on clients when told. */
	private static volatile @Nullable Universe current;
	/**
	 * The universe of what this thread is running now, where that is not the one being played (Phase 7f: with other
	 * galaxies, a server runs several at once): set round a level's tick and a chunk's making ({@link #enter}).
	 */
	private static final ThreadLocal<@Nullable Universe> SCOPED = new ThreadLocal<>();
	/**
	 * The server's home galaxy's universe, and its thread (Phase 7f): what {@link #layout()} gives on that thread outside
	 * a level's tick or a player's packets, whichever galaxy a client of the same game (in single player) is in.
	 */
	private static volatile @Nullable Universe serverHome;
	private static volatile @Nullable Thread serverThread;

	/** Which galaxy of its world it is in: 0 for home's (Phase 7f). */
	private final int galaxy;
	/** The seed every galaxy's shape in its world comes from ({@link dev.outercraft.galaxy.Galaxies#shapeSeed}); 0 where unknown. */
	private final long shapeSeed;

	private final long seed;
	/** Its number: 0 for home, otherwise its star's number in the galaxy's catalog. */
	private final int system;
	/** The galaxy's seed (see {@link #galaxySeed}); only kept for systems other than home's, whose star it is not from. */
	private final long galaxySeed;
	/**
	 * The rules its world was made by ({@link SystemGenerator#RULES_CURRENT}), which its worlds' traits follow: known on
	 * a client too, which is told them. The original rules for one made of bodies alone (tools and tests).
	 */
	private final int rules;
	/** Whether it was made from its world's seed, so other systems can be made the same way (not one sent to a client). */
	private final boolean fromSeed;
	/** Its star in the galaxy's catalog, for systems other than home's (home's is worked out when asked for). */
	private final Galaxy.@Nullable StarSystem starInfo;
	/** A home system's others that have been made or sent, by number. */
	private final Map<Integer, Universe> others = new ConcurrentHashMap<>();
	/** Another system's home system, whose others it can find; null for home's own. */
	private volatile @Nullable Universe homeSystem;
	private final double scale;
	private final List<BodySpec> bodies;
	private final List<List<BodySpec>> children;
	private final List<Belt> belts;
	private final List<OrbitingPlot> plots;
	private final List<List<OrbitingPlot>> plotsAround;
	/** Each body's traits, by index (null for the star). */
	private final List<@Nullable PlanetTraits> traits;
	/** What its star gives its worlds, by the rules of Phase 8; null by the rules before. */
	private final @Nullable SystemTraits systemTraits;

	private Universe(long seed, List<BodySpec> bodies, List<Belt> belts, List<OrbitingPlot> plots, int galaxy, long shapeSeed, int rules) {
		this(seed, 0, 0, rules, false, null, bodies, belts, plots, galaxy, shapeSeed);
	}

	private Universe(long seed, int system, long galaxySeed, int rules, boolean fromSeed, Galaxy.@Nullable StarSystem starInfo,
			List<BodySpec> bodies, List<Belt> belts, List<OrbitingPlot> plots, int galaxy, long shapeSeed) {
		this.seed = seed;
		this.galaxy = galaxy;
		this.shapeSeed = shapeSeed;
		this.system = system;
		this.galaxySeed = galaxySeed;
		this.rules = rules;
		this.fromSeed = fromSeed;
		this.starInfo = starInfo;

		if (system != 0 && starInfo == null) {
			throw new IllegalArgumentException("A system other than home's needs its star from the catalog");
		}
		// By the rules of Phase 8 a planet close round a star this heavy keeps one face to it (Phase 8f). (Sent to a client already
		// locked, it is locked the same again.)
		if (rules >= SystemGenerator.RULES_TRAITS && system != 0 && starInfo != null) {
			bodies = lockSpins(bodies, SystemTraits.of(starInfo, shape()));
		}

		this.bodies = List.copyOf(bodies);
		this.belts = List.copyOf(belts);
		this.plots = List.copyOf(plots);
		this.scale = bodies.isEmpty() ? 1 : bodies.get(0).scale();
		List<List<OrbitingPlot>> around = new ArrayList<>();

		for (int i = 0; i < bodies.size(); i++) {
			around.add(new ArrayList<>());
		}

		for (int i = 0; i < plots.size(); i++) {
			OrbitingPlot plot = plots.get(i);

			if (plot.index() != i || plot.parent() >= bodies.size() || plot.system() != system) {
				throw new IllegalArgumentException("Orbiting plot " + plot.name() + " is listed at the wrong index or goes round no body");
			}

			around.get(plot.parent()).add(plot);
		}

		this.plotsAround = around.stream().map(List::copyOf).toList();

		if (bodies.stream().anyMatch(b -> b.scale() != scale)) {
			throw new IllegalArgumentException("Every body in a universe must be of the same world size");
		}

		List<List<BodySpec>> kids = new ArrayList<>();

		for (int i = 0; i < bodies.size(); i++) {
			kids.add(new ArrayList<>());
		}

		for (BodySpec body : bodies) {
			if (body.index() != bodies.indexOf(body)) {
				throw new IllegalArgumentException("Body " + body.name() + " is listed at the wrong index");
			}

			if (body.system() != system) {
				throw new IllegalArgumentException("Body " + body.name() + " is of system " + body.system() + ", not " + system);
			}

			if (body.orbit() != null && body.orbit().parent() < bodies.size()) {
				kids.get(body.orbit().parent()).add(body);
			}
		}

		this.children = kids.stream().map(List::copyOf).toList();
		double luminosity = light();
		// By the rules of Phase 8 what its star gives its worlds (home's sun, or another galaxy's arrival sun, for system 0).
		SystemTraits stars = rules < SystemGenerator.RULES_TRAITS ? null
				: starInfo == null ? SystemTraits.arrival(shape(), galaxy) : SystemTraits.of(starInfo, shape());
		PlanetTraits[] made = new PlanetTraits[this.bodies.size()];
		List<@Nullable PlanetTraits> worlds = new ArrayList<>();

		for (int i = 0; i < this.bodies.size(); i++) {
			PlanetTraits world = world(i, luminosity, stars, made);
			worlds.add(world == null ? null : world.withTerrain(TerrainRecipe.of(this.bodies.get(i), world, galaxy, rules)));
		}

		this.systemTraits = stars;
		this.traits = Collections.unmodifiableList(worlds);
		List<WorldLook> looks = new ArrayList<>(worlds.size());

		for (int i = 0; i < this.bodies.size(); i++) {
			looks.add(WorldLook.of(this.bodies.get(i), worlds.get(i), stars, rules));
		}

		this.looks = Collections.unmodifiableList(looks);
	}

	/** The bodies, the planets locked to their star with their spins made so ({@link PlanetGenerator#locks}). */
	static List<BodySpec> lockSpins(List<BodySpec> bodies, SystemTraits stars) {
		List<BodySpec> out = new ArrayList<>(bodies);

		for (int i = 0; i < out.size(); i++) {
			BodySpec body = out.get(i);

			if (PlanetGenerator.locks(body, stars) && body.orbit().parent() < bodies.size()) {
				BodySpec star = bodies.get(body.orbit().parent());
				out.set(i, body.withSpin(SystemGenerator.locked(body.orbit(), GravityField.mu(star), PlanetGenerator.lockedFace(body))));
			}
		}

		return out;
	}

	/** How each body looks (Phase 8e), by its place in the list. */
	private final List<WorldLook> looks;

	/** How a body of this universe (or one from another known to it) looks: its plants', water's and sky's colors and its ground's blocks. */
	public WorldLook look(BodySpec body) {
		if (holds(body)) {
			return looks.get(body.index());
		}

		Universe own = own(body);
		return own != this && own.holds(body) ? own.looks.get(body.index()) : WorldLook.NATURAL;
	}

	/**
	 * What the body at a place in the list is like (made once, a moon's after its planet's): by the rules before Phase 8
	 * its type's own traits; by Phase 8's ({@code stars} given) made by {@link PlanetGenerator}, except Cradle and Pebble,
	 * which keep theirs.
	 */
	private @Nullable PlanetTraits world(int i, double luminosity, @Nullable SystemTraits stars, PlanetTraits[] made) {
		if (made[i] != null) {
			return made[i];
		}

		BodySpec body = this.bodies.get(i);
		boolean moon = body.kind() == BodySpec.Kind.MOON;
		// A moon, or the second of twin planets, is as far from the star as the planet it goes round.
		BodySpec parent = moon || body.isSecondTwin() ? parent(body) : null;
		PlanetType type = PlanetType.of(body, parent, luminosity);

		if (type == null) {
			return null;
		}

		double warmth = warmth(moon || body.isSecondTwin() ? parent : body, luminosity);
		PlanetTraits world;

		if (stars == null || body.isCradle() || body.isPebble()) {
			world = PlanetTraits.of(type, warmth);
		} else if (moon && parent != null && body.orbit() != null && body.orbit().parent() < this.bodies.size()) {
			PlanetTraits planet = world(body.orbit().parent(), luminosity, stars, made);
			world = planet == null ? PlanetTraits.of(type, warmth) : PlanetGenerator.moon(body, parent, planet, warmth, stars);
		} else {
			world = moon ? PlanetTraits.of(type, warmth) : PlanetGenerator.planet(body, warmth, stars, rules);
		}

		made[i] = world;
		return world;
	}

	/** What its star gives its worlds, by the rules of Phase 8 ({@link SystemGenerator#RULES_TRAITS}); null by the rules before. */
	public @Nullable SystemTraits systemTraits() {
		return systemTraits;
	}

	/** How warm a planet is against Cradle round a star this bright: Cradle's (or one with no orbit, or none given) 1. */
	private static double warmth(@Nullable BodySpec planet, double luminosity) {
		return planet == null || planet.isCradle() || planet.orbit() == null ? 1 : PlanetType.warmth(planet, luminosity);
	}

	/** What a body of this universe is called (the kind of world nearest its traits); null for the star. */
	public @Nullable PlanetType type(BodySpec body) {
		PlanetTraits world = traits(body);
		return world == null ? null : world.type();
	}

	/** What a body of this universe is like; null for the star. */
	public @Nullable PlanetTraits traits(BodySpec body) {
		if (holds(body)) {
			return traits.get(body.index());
		}

		Universe own = own(body);

		if (own != this && own.holds(body)) {
			return own.traits(body);
		}

		// A body from another universe (a tool's or a test's): worked out in the one it is from, if that is known,
		// as a moon's traits need its planet. The same body can be in universes of more than one set of rules (a
		// world's bodies are the same by the rules of Phase 8, only what they are like differs): then the oldest
		// rules', whatever order they were made in. (The game always has its own universe in scope.)
		Universe from = null;

		for (Universe other : CACHE.values()) {
			if (other != this && other.holds(body) && (from == null || other.rules < from.rules || other.rules == from.rules && other.galaxy < from.galaxy)) {
				from = other;
			}
		}

		if (from != null) {
			return from.traits.get(body.index());
		}

		PlanetType type = PlanetType.of(body, null);
		return type == null ? null
				: PlanetTraits.of(type, body.kind() == BodySpec.Kind.MOON || body.isSecondTwin() ? 1 : warmth(body, PlanetType.starLight(body)));
	}

	/** Whether this very body is one of this universe's. */
	private boolean holds(BodySpec body) {
		BodySpec same = body.index() < traits.size() ? bodies.get(body.index()) : null;
		return same != null && (same == body || same.equals(body));
	}

	/**
	 * The universe for a world seed. Cheap to call repeatedly and safe from any thread: the result is
	 * immutable and cached.
	 */
	public static Universe forSeed(long seed) {
		return forSeed(seed, 1);
	}

	/** The universe for a world seed and world size (see {@link WorldScale}). Cached like {@link #forSeed(long)}. */
	public static Universe forSeed(long seed, double scale) {
		return forSeed(seed, scale, WorldScale.ORBITS_DEFAULT);
	}

	/** The universe for a world seed, world size and orbit size (see {@link WorldScale#ORBITS_DEFAULT}). Cached like {@link #forSeed(long)}. */
	public static Universe forSeed(long seed, double scale, double orbits) {
		return forSeed(seed, scale, orbits, SystemGenerator.RULES_ORIGINAL);
	}

	/**
	 * {@link #forSeed(long, double, double)} by a given set of generation rules (a world's own: {@link SystemGenerator#RULES_CURRENT}).
	 * Without them (tests and tools), the original rules.
	 */
	public static Universe forSeed(long seed, double scale, double orbits, int rules) {
		return forSeed(seed, scale, orbits, rules, 0);
	}

	/**
	 * {@link #forSeed(long, double, double, int)} in galaxy {@code galaxy} of the world (Phase 7f): its arrival system,
	 * made as home's is from a seed of its own ({@link dev.outercraft.galaxy.Galaxies#systemSeed}).
	 */
	public static Universe forSeed(long seed, double scale, double orbits, int rules, int galaxy) {
		return CACHE.computeIfAbsent(new Key(seed, scale, orbits, rules, galaxy), k -> {
			long own = Galaxies.systemSeed(k.seed(), k.galaxy());
			SystemGenerator.Generated system = SystemGenerator.system(own, k.scale(), k.orbits(), k.rules(), k.galaxy());
			return new Universe(own, 0, 0, k.rules(), true, null, system.bodies(), system.belts(), system.plots(), k.galaxy(), Galaxies.shapeSeed(k.seed()));
		});
	}

	/** A system other than home's, as it was sent to a client or worked out elsewhere. Its seed is unknown, so 0. */
	public static Universe of(int system, long galaxySeed, List<BodySpec> bodies, List<Belt> belts, List<OrbitingPlot> plots) {
		return of(system, galaxySeed, bodies, belts, plots, 0, 0, SystemGenerator.RULES_ORIGINAL);
	}

	/**
	 * {@link #of(int, long, List, List, List)} in galaxy {@code galaxy} of its world, whose galaxies' shapes come from
	 * {@code shapeSeed}, made by a world's generation rules.
	 */
	public static Universe of(int system, long galaxySeed, List<BodySpec> bodies, List<Belt> belts, List<OrbitingPlot> plots, int galaxy, long shapeSeed,
			int rules) {
		if (system == 0) {
			return new Universe(0, bodies, belts, plots, galaxy, shapeSeed, rules);
		}

		double scale = bodies.isEmpty() ? 1 : bodies.getFirst().scale(), orbits = bodies.isEmpty() ? WorldScale.ORBITS_DEFAULT : bodies.getFirst().orbits();
		Galaxy made = Galaxy.of(galaxySeed, scale, orbits, GalaxyShape.of(shapeSeed, galaxy));
		return new Universe(0, system, galaxySeed, rules, false, made.systems().get(system), bodies, belts, plots, galaxy, shapeSeed);
	}

	/** A universe made of bodies someone else worked out, with nothing else in orbit. Its seed is unknown, so 0. */
	public static Universe of(List<BodySpec> bodies) {
		return new Universe(0, bodies, List.of(), List.of(), 0, 0, SystemGenerator.RULES_ORIGINAL);
	}

	/** A universe someone else worked out (what a client is sent). Its seed is unknown, so 0. */
	public static Universe of(List<BodySpec> bodies, List<Belt> belts, List<OrbitingPlot> plots) {
		return new Universe(0, bodies, belts, plots, 0, 0, SystemGenerator.RULES_ORIGINAL);
	}

	/** The generation rules its world was made by ({@link SystemGenerator#RULES_CURRENT}), which its worlds' traits follow. */
	public int rules() {
		return rules;
	}

	/** Which galaxy of its world it is in: 0 for home's (Phase 7f). */
	public int galaxy() {
		return galaxy;
	}

	/** The seed every galaxy's shape in its world comes from (0 where it is not known: a tool's or a test's). */
	public long shapeSeed() {
		return shapeSeed;
	}

	/** What its galaxy is like: its kind, size, arms and stars (home's {@link dev.outercraft.galaxy.GalaxyShape#HOME}). */
	public GalaxyShape shape() {
		return GalaxyShape.of(shapeSeed, galaxy);
	}

	/**
	 * Makes {@code universe} what {@link #layout()} gives on this thread until {@link #leave}: round a level's tick or a
	 * chunk's making in another galaxy than the one being played (Phase 7f). Returns what it was, to give to {@link #leave}.
	 */
	public static @Nullable Universe enter(@Nullable Universe universe) {
		Universe before = SCOPED.get();
		SCOPED.set(universe);
		return before;
	}

	/** Undoes {@link #enter}, with what it returned. */
	public static void leave(@Nullable Universe before) {
		SCOPED.set(before);
	}

	/** Works something out with {@code universe} as {@link #layout()} on this thread. */
	public static <T> T within(@Nullable Universe universe, Supplier<T> work) {
		Universe before = enter(universe);

		try {
			return work.get();
		} finally {
			leave(before);
		}
	}

	/**
	 * Makes this the home system that {@link #layout()} returns. A client's copy of the home system the server here (in single player) already holds leaves the server's in
	 * place, as that one can make the other systems. Other systems made or sent before are forgotten when it is
	 * another world's.
	 */
	public static void setCurrent(@Nullable Universe universe) {
		if (universe == null) {
			serverHome = null;
			serverThread = null;
		}

		Universe before = current;

		// A client's copy of the server's own home (single player) is the server's.
		Universe server = serverHome;

		if (universe != null && server != null && server != universe && !universe.canMakeOthers() && server.bodies().equals(universe.bodies())
				&& server.plots().equals(universe.plots())) {
			current = server;
			return;
		}

		if (universe != null && before != null && before != universe && before.canMakeOthers() && !universe.canMakeOthers()
				&& before.bodies().equals(universe.bodies()) && before.plots().equals(universe.plots())) {
			return;
		}

		current = universe;
	}

	/**
	 * The system with this number in the world being played in: home's for 0, otherwise one round that star of the
	 * galaxy. On a server it is made the first time it is asked for; a client has only those it was sent. Null for
	 * one there is not (or not here).
	 */
	public static @Nullable Universe system(int number) {
		return layout().systemFor(number);
	}

	/** Keeps a system a client was sent, among the home system's others, for as long as it plays in this world. */
	public static void register(Universe system) {
		if (system.system() != 0 && system.galaxy() == layout().galaxy()) {
			Universe home = layout(), known = home.others.get(system.system());

			// The same as one made here already (a client in single player) keeps that one.
			if (known == null || !known.bodies().equals(system.bodies()) || !known.plots().equals(system.plots())) {
				system.homeSystem = home;
				home.others.put(system.system(), system);
			}
		}
	}

	/**
	 * The system with this number in this one's world: this one, its home system, or another (see {@link #system(int)}).
	 * Null for one there is not, or one not sent here.
	 */
	public @Nullable Universe systemFor(int number) {
		if (number == system) {
			return this;
		}

		Universe home = system == 0 ? this : homeSystem;

		if (home == null) {
			home = layout();
		}

		if (number == 0) {
			return home;
		}

		Universe known = home.others.get(number);

		// Only the systems round home that can be flown to are real; the galaxy's other stars are only in the sky (Phase 7c.2).
		if (known != null || !home.canMakeOthers() || !Interstellar.of(home).reachable(number)) {
			return known;
		}

		Universe from = home;
		return home.others.computeIfAbsent(number, from::makeOther);
	}

	/** A system of this one's world that has been made or sent already, by number; null if it has not (none is made here). */
	public @Nullable Universe known(int number) {
		if (number == system) {
			return this;
		}

		Universe home = system == 0 ? this : homeSystem != null ? homeSystem : layout();
		return number == 0 ? home : home.others.get(number);
	}

	/** The body with this {@link BodySpec#number() number} in this one's world, or null. */
	public @Nullable BodySpec bodyOfNumber(int number) {
		Universe in = number < 0 ? null : systemFor(BodySpec.systemOf(number));
		return in == null ? null : in.body(BodySpec.indexOf(number));
	}

	/** The orbiting plot with this {@link OrbitingPlot#number() number} in this one's world, or null. */
	public @Nullable OrbitingPlot plotOfNumber(int number) {
		Universe in = number < 0 ? null : systemFor(Math.floorDiv(number, OrbitingPlot.PER_SYSTEM));
		return in == null ? null : in.plot(Math.floorMod(number, OrbitingPlot.PER_SYSTEM));
	}

	/** Whether other systems can be made from this one: it is a home system made from its world's seed. */
	private boolean canMakeOthers() {
		return system == 0 && fromSeed;
	}

	/** Another system of this home system's world, made from its seed and the galaxy's star. */
	private Universe makeOther(int number) {
		Galaxy galaxy = Galaxy.of(this);
		Galaxy.StarSystem star = galaxy.systems().get(number);
		SystemGenerator.Generated made = SystemGenerator.otherSystem(seed, number, star, scale, orbits(), galaxy.seed(), rules, SystemTraits.of(star, shape()));
		Universe other = new Universe(0, number, galaxy.seed(), rules, false, star, made.bodies(), made.belts(), made.plots(), this.galaxy, shapeSeed);
		other.homeSystem = this;
		return other;
	}

	/** Its star in the galaxy's catalog: its kind, temperature, brightness and mass, and where it is. */
	public Galaxy.StarSystem starSystem() {
		return starInfo != null ? starInfo : Galaxy.of(this).home();
	}

	/** How bright its star is, the sun's (home's) being 1, as its worlds feel it by its world's rules ({@link PlanetType#felt}). */
	public double light() {
		return starInfo == null ? 1 : PlanetType.felt(starInfo.luminosity(), rules);
	}

	/** The system a body belongs to: this one, or the one it is from if that is known. */
	public Universe own(BodySpec body) {
		if (body.system() == system) {
			return this;
		}

		Universe own = systemFor(body.system());
		return own != null ? own : this;
	}

	/** The system an orbiting plot belongs to: this one, or the one it is from if that is known. */
	public Universe own(OrbitingPlot plot) {
		if (plot.system() == system) {
			return this;
		}

		Universe own = systemFor(plot.system());
		return own != null ? own : this;
	}

	/** Its number: 0 for home, otherwise its star's number in the galaxy's catalog. */
	public int system() {
		return system;
	}

	/** Whether it is the home system. */
	public boolean isHome() {
		return system == 0;
	}

	/** The galaxy's seed, the same for every system of a world: from the home star's (see {@link dev.outercraft.galaxy.Galaxy}). */
	public long galaxySeed() {
		if (system != 0) {
			return galaxySeed;
		}

		for (BodySpec body : bodies) {
			if (body.isStar()) {
				return Galaxy.seedFor(body.seed());
			}
		}

		return 0;
	}

	/**
	 * The universe being played in, for code that has no world seed to hand (clients, mixins,
	 * geometry). Before anything has been set, the seed-0 universe: its first three bodies (home
	 * planet, moon and star) are the same in every world, which is enough for tests and tools.
	 */
	public static Universe layout() {
		Universe u = SCOPED.get();

		if (u != null) {
			return u;
		}

		Universe server = serverHome;

		if (server != null && Thread.currentThread() == serverThread) {
			return server;
		}

		u = current;
		return u != null ? u : server != null ? server : forSeed(0);
	}

	/** The server's home galaxy's universe, or null where none is (a world that is not OuterCraft's, or no server). */
	public static @Nullable Universe serverHome() {
		return serverHome;
	}

	/**
	 * On a server, as its home galaxy's level starts: its universe, what {@link #layout()} gives on the server's thread
	 * outside anything of another galaxy; and what the game plays in until a client is told otherwise.
	 */
	public static void setServerHome(@Nullable Universe universe, @Nullable Thread thread) {
		serverHome = universe;
		serverThread = thread;
		current = universe;
	}

	public long seed() {
		return seed;
	}

	/** How far apart its bodies are, as a share of the usual (see {@link WorldScale#ORBITS_DEFAULT}). */
	public double orbits() {
		return bodies.isEmpty() ? WorldScale.ORBITS_DEFAULT : bodies.get(0).orbits();
	}

	/** The world's size (see {@link WorldScale}). */
	public double scale() {
		return scale;
	}

	public List<BodySpec> bodies() {
		return bodies;
	}

	/** The body new players start on; in another system, the one its arrivals come to ({@link SystemGenerator#arrival}). */
	public BodySpec home() {
		return system == 0 ? bodies.get(SystemGenerator.HOME) : bodies.get(SystemGenerator.arrival(this));
	}

	public BodySpec star() {
		return bodies.get(system == 0 ? SystemGenerator.STAR : PlotLayout.OTHER_STAR);
	}

	/** The body with this index, or {@code null} if there is none (including for -1). */
	public BodySpec body(int index) {
		return index >= 0 && index < bodies.size() ? bodies.get(index) : null;
	}

	/** The body this one orbits, or null for the star. */
	public @Nullable BodySpec parent(BodySpec body) {
		Universe own = own(body);
		return body.orbit() == null ? null : own.body(body.orbit().parent());
	}

	/** The other of a pair of twin planets (Phase 9), or null for a body that is not one. */
	public @Nullable BodySpec twin(BodySpec body) {
		return body.isTwin() ? own(body).body(body.twin()) : null;
	}

	/**
	 * The body that goes round the star itself, on whose orbit this one's year and warmth depend: itself for most planets, its
	 * planet for a moon, the first of the pair for the second of twin planets. The star for the star; a body whose star is not
	 * known (one on its own, in a test) goes round nothing further than the last body that is.
	 */
	public BodySpec aroundStar(BodySpec body) {
		BodySpec b = body;

		while (b.orbit() != null) {
			BodySpec parent = parent(b);

			if (parent == null || parent.isStar()) {
				break;
			}

			b = parent;
		}

		return b;
	}

	/**
	 * The pull that keeps a body on its orbit: its parent's, or for the second of a pair of twin planets the two's together, as
	 * each pulls the other round. For its {@link Orbit#period} and where it is on it; 0 where its parent is not known.
	 */
	public double orbitMu(BodySpec body) {
		BodySpec parent = parent(body);
		return parent == null ? 0 : GravityField.mu(parent) + (body.isSecondTwin() ? GravityField.mu(body) : 0);
	}

	/** The bodies that orbit this one. */
	public List<BodySpec> children(BodySpec body) {
		Universe own = own(body);
		return body.index() < own.children.size() && own.bodies.get(body.index()) == body ? own.children.get(body.index()) : List.of();
	}

	/**
	 * The body whose face plot contains this block column, or {@code null} (empty space, or a star too big for its
	 * ground): a planet or moon, or a star with its lava sea ({@link BodySpec#hasGround}). In any system of the world,
	 * not only this one.
	 */
	public BodySpec bodyAt(int blockX, int blockZ) {
		BodySpec body = bodyOfNumber(geometry().bodyIndexAt(blockX, blockZ));
		return body != null && body.hasGround() ? body : null;
	}

	/**
	 * The star whose face plot contains this block column, or {@code null}: its ground is a sea of lava, a thin
	 * shell of it (Phase 7d, {@link dev.outercraft.worldgen.StarGround}). In any system of the world.
	 */
	public @Nullable BodySpec starAt(int blockX, int blockZ) {
		BodySpec body = bodyOfNumber(geometry().bodyIndexAt(blockX, blockZ));
		return body != null && body.isStar() && StarGround.fits(body) ? body : null;
	}

	/**
	 * The body whose space contains this block, or {@code null}: a planet's or moon's space plot, or a star's sphere
	 * between the stars (Phase 7c.3). In any system of the world.
	 */
	public BodySpec spaceBodyAt(double x, double y, double z) {
		if (Interstellar.isIn(x, y, z)) {
			int number = Interstellar.of(this).within(x, y, z);
			Universe there = number < 0 ? null : systemFor(number);
			return there == null ? null : there.star();
		}

		return bodyOfNumber(geometry().spaceBodyIndexAt((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z)));
	}

	/** The layout of this one's world ({@link PlotLayout}), which its size and orbit size decide. */
	public PlotLayout.Geometry geometry() {
		return PlotLayout.Geometry.of(scale, orbits());
	}

	/**
	 * The frame (a face map, a body's space, or an orbiting plot) that this place belongs to, or {@code null} (between
	 * the stars, or nowhere). Face maps and orbiting plots are found by column, spaces in three dimensions.
	 */
	public @Nullable Frame frameAt(double x, double y, double z) {
		int blockX = (int) Math.floor(x), blockZ = (int) Math.floor(z);
		BodySpec body = bodyAt(blockX, blockZ);

		if (body != null || (body = starAt(blockX, blockZ)) != null) {
			return new Frame(body, geometry().faceAt(blockX));
		}

		body = spaceBodyAt(x, y, z);

		if (body != null) {
			return new Frame(body, null);
		}

		OrbitingPlot plot = plotAt(blockX, blockZ);
		return plot == null ? null : Frame.of(own(plot).bodies.get(plot.parent()), plot);
	}

	/**
	 * The frame with blocks that this column belongs to: a face map or an orbiting plot, found by column alone; null
	 * elsewhere (spaces, between the stars, the gaps between plots). For what only happens on the ground.
	 */
	public @Nullable Frame groundFrameAt(double x, double z) {
		int blockX = (int) Math.floor(x), blockZ = (int) Math.floor(z);
		BodySpec body = bodyAt(blockX, blockZ);

		if (body != null || (body = starAt(blockX, blockZ)) != null) {
			return new Frame(body, geometry().faceAt(blockX));
		}

		OrbitingPlot plot = plotAt(blockX, blockZ);
		return plot == null ? null : Frame.of(own(plot).bodies.get(plot.parent()), plot);
	}

	/** The asteroid belts. */
	public List<Belt> belts() {
		return belts;
	}

	/** Everything in orbit with blocks of its own: the belts' clusters. */
	public List<OrbitingPlot> plots() {
		return plots;
	}

	/** The orbiting plot with this index, or null. */
	public @Nullable OrbitingPlot plot(int index) {
		return index >= 0 && index < plots.size() ? plots.get(index) : null;
	}

	/** The orbiting plots that go round a body. */
	public List<OrbitingPlot> plotsAround(BodySpec body) {
		Universe own = own(body);
		return body.index() < own.plotsAround.size() && own.bodies.get(body.index()) == body ? own.plotsAround.get(body.index()) : List.of();
	}

	/** The orbiting plot whose part of the world contains this block column, or null. In any system of the world. */
	public @Nullable OrbitingPlot plotAt(int blockX, int blockZ) {
		return plotOfNumber(geometry().orbitingIndexAt(blockX, blockZ));
	}

	public Optional<OrbitingPlot> plotByName(String name) {
		return plots.stream().filter(p -> p.name().equalsIgnoreCase(name)).findFirst();
	}

	/** Where an orbiting plot's middle is relative to the star, and how fast it moves, at time {@code t}. Either output may be null. */
	public void stateOf(OrbitingPlot plot, double t, @Nullable Vector3d position, @Nullable Vector3d velocity) {
		BodySpec parent = own(plot).bodies.get(plot.parent());
		stateOf(parent, t, position, velocity);

		if (position != null) {
			position.add(plot.offset(parent, t, new Vector3d()));
		}

		if (velocity != null) {
			velocity.add(plot.velocity(parent, t, new Vector3d()));
		}
	}


	public Optional<BodySpec> byName(String name) {
		String wanted = name.toLowerCase(Locale.ROOT);
		return bodies.stream().filter(b -> b.name().toLowerCase(Locale.ROOT).equals(wanted)).findFirst();
	}

	/**
	 * Radius of a body's region of influence: inside it, only this body's gravity is felt and its
	 * space frame is used; outside it, its parent's. Set from the body's own size so that there is
	 * always room to orbit it (six ceilings for a planet, three for a moon), or wider where its moons
	 * need it (see {@link BodySpec#usualInfluence}). Infinite for the star.
	 */
	public static double influenceRadius(BodySpec body) {
		return body.influence();
	}

	/**
	 * Where a body is relative to the star, and how fast it is going, at time {@code t} (game ticks).
	 * Either output may be null.
	 *
	 * <p>The first of a pair of twin planets (Phase 9) circles the middle the two share, on the other side of it from its
	 * twin, by its twin's share of their pull: that middle is what follows the first's orbit round the star. (Moons are too
	 * light to move their planets.)
	 */
	public void stateOf(BodySpec body, double t, @Nullable Vector3d position, @Nullable Vector3d velocity) {
		if (position != null) {
			position.zero();
		}

		if (velocity != null) {
			velocity.zero();
		}

		Vector3d p = new Vector3d(), v = new Vector3d();
		Universe own = own(body);

		for (BodySpec b = body; b != null && b.orbit() != null; b = own.parent(b)) {
			BodySpec parent = own.parent(b);

			if (parent == null) {
				break;
			}

			b.orbit().stateAt(own.orbitMu(b), t, position == null ? null : p, velocity == null ? null : v);

			if (position != null) {
				position.add(p);
			}

			if (velocity != null) {
				velocity.add(v);
			}

			BodySpec second = b.isTwin() && !b.isSecondTwin() ? own.body(b.twin()) : null;

			if (second != null) {
				double pull = own.orbitMu(second), share = GravityField.mu(second) / pull;
				second.orbit().stateAt(pull, t, position == null ? null : p, velocity == null ? null : v);

				if (position != null) {
					position.fma(-share, p);
				}

				if (velocity != null) {
					velocity.fma(-share, v);
				}
			}
		}
	}

	/** Where {@code body} is relative to {@code from} (and how fast it moves relative to it) at time {@code t}. */
	public void relativeState(BodySpec body, BodySpec from, double t, @Nullable Vector3d position, @Nullable Vector3d velocity) {
		Vector3d p = position == null ? null : new Vector3d(), v = velocity == null ? null : new Vector3d();
		stateOf(body, t, position, velocity);
		stateOf(from, t, p, v);

		if (position != null) {
			position.sub(p);
		}

		if (velocity != null) {
			velocity.sub(v);
		}
	}
}
