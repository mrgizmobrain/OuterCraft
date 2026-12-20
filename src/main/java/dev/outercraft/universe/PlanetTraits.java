package dev.outercraft.universe;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import java.util.function.Predicate;

import org.jspecify.annotations.Nullable;

import dev.outercraft.universe.PlanetType.Air;
import dev.outercraft.worldgen.TerrainRecipe;

/**
 * What a world is like, as traits that can take any value between the ten kinds of world (Phase 8): how warm it is,
 * its air, its seas, how frozen, dry and volcanic it is, how rich in metal, how much lives on it and below, and the
 * features it has. Every question about a world ("how cold?", "are its seas lava?") is asked of these rather than of
 * which {@link PlanetType} it is. The type stays as what the world is called: the named point nearest its traits.
 *
 * <p>Worlds made by the rules before Phase 8 ({@link SystemGenerator#RULES_SHRINK} and older) have exactly their type's
 * traits ({@link #of(PlanetType, double)}), so every answer about them is what it was. Pure math, so server and client,
 * knowing the same bodies, always agree.
 *
 * @param type        what it is called: the kind of world nearest it
 * @param warmth      how warm it is against Cradle (1), from its star's light and distance ({@link PlanetType#warmth}); a
 *                    moon's is its planet's
 * @param air         what its air is like
 * @param airDensity  how dense its air is, as {@link Air#density}: 0 for none, 1 for Cradle's
 * @param toxicity    how poisonous and hazy its air is, 0 to 1: a hothouse's is 1
 * @param sea         what its seas are
 * @param oceanShare  the share of its surface that is ocean basin
 * @param ice         how frozen it is, 0 to 1: a frozen world's 1 (its open water ice, blizzards over it, the cold biting)
 * @param dryness     how dry its climate is, 0 to 1: a desert's 1 (dunes, little rain, more gold and iron)
 * @param volcanism   how volcanic it is, 0 to 1
 * @param metals      how rich in metal its ground is, Cradle's being 1: a scorched world's iron core is a big share of it
 * @param life        how much lives on its surface, 0 to {@link PlanetGenerator#MOST_LIFE} (Cradle's 1)
 * @param lifeBelow   how much lives deep below its surface, 0 to 1: a frozen world's warm caverns
 * @param features    the features it has
 * @param terrain     how its ground is shaped, when by a terrain recipe (Phase 8b: {@link dev.outercraft.worldgen.TerrainRecipe}); null for
 *                    the hand-made ground of the rules before
 */
public record PlanetTraits(PlanetType type, double warmth, Air air, double airDensity, double toxicity, Sea sea, double oceanShare, double ice,
		double dryness, double volcanism, double metals, double life, double lifeBelow, Set<Feature> features,
		@Nullable TerrainRecipe terrain) {

	/** What a world's seas are. */
	public enum Sea {
		/** Water, frozen over where it is cold enough. */
		WATER,
		/** Lava: a hothouse's basins. */
		LAVA,
		/** No seas: its basins are dry low ground. */
		NONE
	}

	/** The features a world can have. */
	public enum Feature {
		/** Gas nearly all the way down: its "ground" is the top of its deck of cloud ({@code GiantClouds}). */
		GIANT,
		/** It keeps every crater it is hit by, as moons do: airless, with no weather to wear them down. */
		CRATERS,
		/** Fields of dunes on its plains, their crests running from pole to pole. */
		DUNES,
		/** Volcanoes: a hothouse's over its land, a volcanic moon's all over. */
		VOLCANOES,
		/** The game's own sulfur caves, most of its deep ground. */
		SULFUR_CAVES,
		/** Warm green caverns and a buried sea deep under a frozen crust. */
		FROZEN_CAVERNS,
		/** An icy moon's crust: smooth young ice crossed by cracks, geysers, and an ocean hidden under it. */
		ICY_CRUST,
		/** Phase 8f: it keeps one face to its star (close round a dim one): endless day on one side, endless night on the other, a livable ring between. */
		LOCKED,
		/** Phase 8f: fields of crystal spires on its ground (a world rich in metals): amethyst, quartz, calcite and tinted glass, glowing clusters. */
		CRYSTALS,
		/** Phase 8f: a thin, lifeless crust over huge lit caverns, green with life (with {@link #FROZEN_CAVERNS}, which make them, grown big). */
		HOLLOW,
		/** Phase 8f: giant mushrooms and huge crimson and warped fungi in place of trees, on mycelium and nylium, spores in the air. */
		FUNGAL
	}

	/** An ocean world's share of ocean basin, and Cradle's: between them a world is more or less of an ocean world ({@link #oceanic}). */
	public static final double OCEAN_WORLD_SHARE = 0.85, CRADLE_SHARE = 1.0 / 3;

	public PlanetTraits {
		features = features.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(features));
	}

	/** Traits with the hand-made ground of the rules before Phase 8b (no terrain recipe). */
	public PlanetTraits(PlanetType type, double warmth, Air air, double airDensity, double toxicity, Sea sea, double oceanShare, double ice, double dryness,
			double volcanism, double metals, double life, double lifeBelow, Set<Feature> features) {
		this(type, warmth, air, airDensity, toxicity, sea, oceanShare, ice, dryness, volcanism, metals, life, lifeBelow, features, null);
	}

	/** The same traits, with their ground shaped by this terrain recipe. */
	public PlanetTraits withTerrain(@Nullable TerrainRecipe recipe) {
		return new PlanetTraits(type, warmth, air, airDensity, toxicity, sea, oceanShare, ice, dryness, volcanism, metals, life, lifeBelow, features, recipe);
	}

	/** A body's traits in the universe being played in ({@link Universe#layout()}); null for the star. */
	public static @Nullable PlanetTraits of(BodySpec body) {
		return Universe.layout().traits(body);
	}

	/** A body's traits in a universe; null for the star. */
	public static @Nullable PlanetTraits of(Universe universe, BodySpec body) {
		return universe.traits(body);
	}

	/** Whether a body is a world (not the star) passing a test, in the universe being played in: as {@code is(body, PlanetTraits::frozen)}. */
	public static boolean is(BodySpec body, Predicate<PlanetTraits> test) {
		PlanetTraits world = of(body);
		return world != null && test.test(world);
	}

	/**
	 * A type's own traits, as worlds made before Phase 8 have them: every answer about such a world is what it was when
	 * it was asked of its type.
	 *
	 * @param warmth how warm the world is against Cradle (see {@link PlanetType#warmth})
	 */
	public static PlanetTraits of(PlanetType type, double warmth) {
		Air air = type.air();
		return switch (type) {
			case TEMPERATE -> new PlanetTraits(type, warmth, air, air.density(), 0, Sea.WATER, CRADLE_SHARE, 0, 0, 0, 1, 1, 0, Set.of());
			case OCEAN -> new PlanetTraits(type, warmth, air, air.density(), 0, Sea.WATER, OCEAN_WORLD_SHARE, 0, 0, 0, 1, 1, 0, Set.of());
			case DESERT -> new PlanetTraits(type, warmth, air, air.density(), 0, Sea.WATER, 0.12, 0, 1, 0, 1, 1, 0, Set.of(Feature.DUNES));
			case SCORCHED -> new PlanetTraits(type, warmth, air, air.density(), 0, Sea.NONE, 0.2, 0, 0, 0, 2, 0, 0, Set.of(Feature.CRATERS));
			case HOTHOUSE -> new PlanetTraits(type, warmth, air, air.density(), 1, Sea.LAVA, 0.3, 0, 0, 1, 1, 0, 0,
					Set.of(Feature.VOLCANOES, Feature.SULFUR_CAVES));
			case FROZEN -> new PlanetTraits(type, warmth, air, air.density(), 0, Sea.WATER, 0.25, 1, 0, 0, 1, 0, 1, Set.of(Feature.FROZEN_CAVERNS));
			case GAS_GIANT -> new PlanetTraits(type, warmth, air, air.density(), 0, Sea.NONE, CRADLE_SHARE, 0, 0, 0, 1, 0, 0, Set.of(Feature.GIANT));
			case ROCKY_MOON -> new PlanetTraits(type, warmth, air, air.density(), 0, Sea.NONE, CRADLE_SHARE, 0, 0, 0, 1, 0, 0, Set.of());
			case ICY_MOON -> new PlanetTraits(type, warmth, air, air.density(), 0, Sea.NONE, CRADLE_SHARE, 0, 0, 0, 1, 0, 0, Set.of(Feature.ICY_CRUST));
			case VOLCANIC_MOON -> new PlanetTraits(type, warmth, air, air.density(), 0, Sea.NONE, CRADLE_SHARE, 0, 0, 1, 1, 0, 0,
					Set.of(Feature.VOLCANOES));
		};
	}

	/** A type's own traits at Cradle's warmth: for asking about a kind of world in general (tests and tools). */
	public static PlanetTraits of(PlanetType type) {
		return of(type, 1);
	}

	/** Whether it has a feature. */
	public boolean has(Feature feature) {
		return features.contains(feature);
	}

	/** Whether it is a gas giant: no ground, its "ground" the top of its deck of cloud. */
	public boolean giant() {
		return has(Feature.GIANT);
	}

	/** Whether its seas are water (frozen over where it is cold enough). */
	public boolean hasWater() {
		return sea == Sea.WATER;
	}

	/** Whether its seas are lava. */
	public boolean hasLavaSeas() {
		return sea == Sea.LAVA;
	}

	/** Whether its basins hold a sea, of water or lava. */
	public boolean hasSeas() {
		return sea != Sea.NONE;
	}

	/** Whether it keeps the craters it is hit by, as moons do. */
	public boolean cratered() {
		return has(Feature.CRATERS);
	}

	/** Whether nothing lives on its surface: its own biomes carry no animals or plants. */
	public boolean lifeless() {
		return life < 0.5;
	}

	/** Whether its life is deep below a lifeless surface. */
	public boolean livesBelow() {
		return lifeless() && lifeBelow >= 0.5;
	}

	/** Whether it is a frozen world: its open water ice, blizzards over it, its cold biting. */
	public boolean frozen() {
		return ice >= 0.5;
	}

	/** Whether its climate is a desert's: dry, little rain, dunes on its plains. */
	public boolean dry() {
		return dryness >= 0.5;
	}

	/** Whether its air is hazy with poison: a hothouse's orange sky, fog and clouds. */
	public boolean hazy() {
		return toxicity > 0;
	}

	/**
	 * How much of an ocean world it is, 0 to 1: 0 with Cradle's share of ocean or less, 1 with an ocean world's (its land
	 * in archipelagos, its basins deeper, its climate milder from pole to pole, its caves flooded).
	 */
	public double oceanic() {
		return Math.clamp((oceanShare - CRADLE_SHARE) / (OCEAN_WORLD_SHARE - CRADLE_SHARE), 0, 1);
	}

	/** Whether it is an ocean world: more of one than not ({@link #oceanic}). */
	public boolean oceanWorld() {
		return oceanic() >= 0.5;
	}
}
