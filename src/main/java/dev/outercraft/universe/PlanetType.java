package dev.outercraft.universe;

import org.jspecify.annotations.Nullable;

import dev.outercraft.physics.GravityField;

/**
 * What a world is called (Phase 8: the named point nearest its {@link PlanetTraits}, which every question about it
 * asks), and before Phase 8 what kind of world a body was, worked out from physics alone (so server and client, knowing the
 * same bodies, always agree): how warm it is (from its distance to the star, against Cradle's), and
 * how big (a strong pull holds on to air, warmth drives it off). Close in, small worlds are scorched
 * bare (airless, cratered, rich in metal) and big ones smother in thick toxic haze (a red waste under
 * it, with seas of lava and sulfur caves below); from round Cradle's distance a
 * little way out, big worlds are oceans and middling ones oceans or temperate, small ones dry deserts
 * with thin air; farther out worlds freeze (middling ones are cold deserts): a lifeless crust of snow,
 * ice and obsidian over warm green caverns. Past the frost line big ones are gas giants, cloud riddled
 * with holes. Cradle is always temperate. Moons are icy round gas giants,
 * volcanic when they orbit close to a big planet (kneaded hot by its pull), rocky otherwise; Pebble
 * is always rocky.
 */
public enum PlanetType {
	TEMPERATE("temperate world", Air.BREATHABLE),
	OCEAN("ocean world", Air.BREATHABLE),
	DESERT("desert world", Air.THIN),
	SCORCHED("scorched world", Air.NONE),
	HOTHOUSE("hothouse world", Air.TOXIC),
	FROZEN("frozen world", Air.THIN),
	GAS_GIANT("gas giant", Air.GAS),
	ROCKY_MOON("rocky moon", Air.NONE),
	ICY_MOON("icy moon", Air.NONE),
	VOLCANIC_MOON("volcanic moon", Air.NONE);

	/** What a world's air is like. */
	public enum Air {
		/** Air like Cradle's. */
		BREATHABLE(1, "breathable", "Its air is good to breathe."),
		/** Thin: breathable, but a player's air runs down slowly in it (see {@code LocalAir}). */
		THIN(0.37, "thin air", "Its air is thin: you can breathe it for a while, but your air runs down slowly, the faster the harder you work."),
		/** Thick and poisonous. */
		TOXIC(3, "toxic air", "Its thick air is poisonous."),
		/** A giant's endless gas, unbreathable. */
		GAS(6, "gas", "It is gas nearly all the way down, and none of it can be breathed."),
		/** None at all: a vacuum. */
		NONE(0, "airless", "It has no air.");

		private final double density;
		private final String shortName, description;

		Air(double density, String shortName, String description) {
			this.density = density;
			this.shortName = shortName;
			this.description = description;
		}

		/** A word or two for it, as in "desert world, thin air". */
		public String shortName() {
			return shortName;
		}

		/** A sentence about it. */
		public String description() {
			return description;
		}

		/** How dense it is: 0 for none, 1 for air like Cradle's. Meteors burn up in it and fall through it by this. */
		public double density() {
			return density;
		}

		/**
		 * Whether it can be breathed at all: air like Cradle's, and thin air (which creatures live in,
		 * though a player's air runs down slowly in it).
		 */
		public boolean breathable() {
			return this == BREATHABLE || this == THIN;
		}

		/** Whether there is any air at all: sound carries, fire streams off what comes in fast, clouds can form. */
		public boolean any() {
			return this != NONE;
		}
	}

	/**
	 * How warm a planet is, relative to Cradle at its distance (1); the edges of the zones by warmth:
	 * hot, warm, then the zone where water stays liquid (wide, as thicker air keeps cooler worlds
	 * warm enough), cold, and past the frost line.
	 */
	static final double HOT = 1.3, WARM = 1.12, COOL = 0.76, FROST_LINE = 0.68;
	/** Planets up to this half-width (at 1x) are small, from the second big. */
	static final int SMALL = 80, BIG = 144;
	/** A moon this many of its planet's ceilings out or closer is kneaded by its pull. */
	static final double TIDAL = 3.5;

	private final String friendlyName;
	private final Air air;

	PlanetType(String friendlyName, Air air) {
		this.friendlyName = friendlyName;
		this.air = air;
	}

	public String friendlyName() {
		return friendlyName;
	}

	public Air air() {
		return air;
	}

	/** Its own traits ({@link PlanetTraits#of(PlanetType)}): what worlds of this type were like before Phase 8. */
	public PlanetTraits traits() {
		return PlanetTraits.of(this);
	}

	/** Whether its seas are water (frozen over on cold worlds); scorched worlds, hothouses and gas giants have none. */
	public boolean hasWater() {
		return traits().hasWater();
	}

	/** Whether its seas are lava: a hothouse's basins. */
	public boolean hasLavaSeas() {
		return traits().hasLavaSeas();
	}

	/** Whether its basins hold a sea, of water or lava. */
	public boolean hasSeas() {
		return traits().hasSeas();
	}

	/** Whether it keeps the craters it is hit by, as moons do: scorched worlds are pocked all over. */
	public boolean cratered() {
		return traits().cratered();
	}

	public boolean isMoon() {
		return this == ROCKY_MOON || this == ICY_MOON || this == VOLCANIC_MOON;
	}

	/**
	 * Whether nothing lives on its surface: every world with toxic air or none is lifeless, and so are gas giants and
	 * frozen worlds (whose life is all in their caverns, see {@link #livesBelow}).
	 */
	public boolean lifeless() {
		return traits().lifeless();
	}

	/** Whether its life is deep below a lifeless surface: frozen worlds' warm caverns. */
	public boolean livesBelow() {
		return traits().livesBelow();
	}

	/** A body's type, finding a moon's planet in the universe; null for the star. */
	public static @Nullable PlanetType of(Universe universe, BodySpec body) {
		return universe.type(body);
	}

	/**
	 * A body's type in the universe being played in ({@link Universe#layout()}); null for the star. A
	 * body from elsewhere is typed on its own (a moon then as rocky, its planet unknown).
	 */
	public static @Nullable PlanetType of(BodySpec body) {
		return Universe.layout().type(body);
	}

	/**
	 * A body's type; null for the star.
	 *
	 * @param parent a moon's planet, or for the second of twin planets the first (unused for other planets)
	 */
	public static @Nullable PlanetType of(BodySpec body, @Nullable BodySpec parent) {
		return of(body, parent, starLight(body));
	}

	/**
	 * {@link #of(BodySpec, BodySpec)} round a star this bright (the sun's, Lantern's, is 1): see {@link #warmth(BodySpec, double)}.
	 */
	public static @Nullable PlanetType of(BodySpec body, @Nullable BodySpec parent, double luminosity) {
		if (body.isStar()) {
			return null;
		}

		if (body.kind() == BodySpec.Kind.MOON) {
			if (body.isPebble() || parent == null || body.orbit() == null) {
				return ROCKY_MOON;
			}

			boolean close = body.orbit().semiMajorAxis() <= TIDAL * parent.ceilingRadius();
			PlanetType planet = of(parent, null, luminosity);

			if (planet == GAS_GIANT) {
				return close ? VOLCANIC_MOON : ICY_MOON;
			}

			return close && size(parent) >= BIG ? VOLCANIC_MOON : ROCKY_MOON;
		}

		if (body.isCradle() || body.orbit() == null) {
			return TEMPERATE;
		}

		// The second of twin planets is as warm as the first, which its own orbit is round (unknown here, as warm as Cradle).
		double warmth = !body.isSecondTwin() ? warmth(body, luminosity) : parent == null ? 1 : warmth(parent, luminosity);
		int size = size(body);
		boolean small = size <= SMALL, big = size >= BIG;

		if (warmth > HOT) {
			return big ? HOTHOUSE : SCORCHED;
		}

		if (warmth > WARM) {
			return big ? HOTHOUSE : small ? SCORCHED : DESERT;
		}

		if (warmth > COOL) {
			// Big ones drown; middling ones are oceans or like Cradle, as their water fell.
			return big ? OCEAN : small ? DESERT : (body.seed() & 1) == 0 ? OCEAN : TEMPERATE;
		}

		if (warmth > FROST_LINE) {
			return small || big ? FROZEN : DESERT;
		}

		return big ? GAS_GIANT : FROZEN;
	}

	/**
	 * How warm a planet is, relative to Cradle: starlight falls off with the square of distance, warmth roughly
	 * as its square root. Distances are measured against Cradle's, so a world with smaller or bigger orbits
	 * ({@link WorldScale#ORBITS_DEFAULT}) has the same kinds of planets. Of a planet that goes round the star itself: for the
	 * second of twin planets, ask of the first ({@link Universe#aroundStar}).
	 */
	public static double warmth(BodySpec planet) {
		return warmth(planet, starLight(planet));
	}

	/**
	 * {@link #warmth(BodySpec)} round a star this bright (the sun's, Lantern's, is 1): its light falls on the planet
	 * that many times stronger, so it is warmer by the fourth root of that, as a real planet's temperature goes. A dim
	 * red dwarf's planets are cold unless close in; a blue giant's are all scorched.
	 */
	public static double warmth(BodySpec planet, double luminosity) {
		return Math.pow(luminosity, 0.25) * Math.sqrt(GravityField.HOME_ORBIT_RADIUS * planet.scale() * planet.orbits() / planet.orbit().semiMajorAxis());
	}

	/** How bright a body's star is, the sun's (Lantern's) being 1: home's is, other systems' from the galaxy's catalog. */
	public static double starLight(BodySpec body) {
		if (body.isHomeSystem()) {
			return 1;
		}

		Universe system = Universe.system(body.system());
		return system == null ? 1 : system.light();
	}

	/** Light dimmer than this (the sun's being 1) and brighter than the sun's counts for less than it is, by this power ({@link #felt}). */
	private static final double DIM_LIGHT = SystemGenerator.CLOSEST_SPREAD * SystemGenerator.CLOSEST_SPREAD, FELT_POWER = 0.35;

	/**
	 * How bright a star counts for how warm its worlds are, the sun being 1. Planets here are far bigger against their orbits
	 * than real ones, so they can't crowd as close round a dim star as its warmth asks for, nor keep as far from a bright one:
	 * four in five of all stars had only frozen worlds and gas giants, and giant stars only scorched ones. Since
	 * {@link SystemGenerator#RULES_VARIED} dim stars warm their worlds more than their light alone would, and bright ones less.
	 */
	public static double felt(double luminosity, int rules) {
		if (rules < SystemGenerator.RULES_VARIED) {
			return luminosity;
		}

		return luminosity > 1 ? Math.pow(luminosity, FELT_POWER) : luminosity < DIM_LIGHT ? DIM_LIGHT * Math.pow(luminosity / DIM_LIGHT, FELT_POWER) : luminosity;
	}

	/** A body's half-width at 1x. */
	static int size(BodySpec body) {
		return (int) Math.round(body.halfWidth() / body.scale());
	}
}
