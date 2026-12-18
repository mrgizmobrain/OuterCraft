package dev.outercraft.worldgen;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.SystemGenerator;

/**
 * How a world's ground is shaped by the rules of Phase 8 ({@link SystemGenerator#RULES_TRAITS}), drawn from its traits
 * and seed. Part of a world's traits ({@link PlanetTraits#terrain}), so server and client, knowing the same bodies and
 * rules, shape it alike.
 *
 * <p>Cradle and worlds like it (water seas, air to breathe, life, neither frozen nor dry) have the game's own land
 * ({@link VanillaShape}): its continents, rivers, beaches, plateaus and peaks, in 3D ({@link GroundDensity}), and its
 * biomes; an ocean world's more sea, a drier one's more land. Other planets keep their own land ({@link PlanetTerrain}:
 * continents, ranges, dunes, craters), with landforms their traits bring: terraced mesas and salt plains on dry worlds,
 * canyons cut into high plains, spires on low-gravity worlds; and low-gravity worlds' land in 3D too, strongly, with
 * overhangs, arches, floating rocks and sinkholes. Moons and gas giants keep their ground, and every world made before
 * Phase 8 its own.
 *
 * @param source     where its land's height comes from
 * @param strength   how strongly 3D noise shapes the ground (overhangs, arches, hollows), against the game's own (1); 0
 *                   for one height per column (a world of its own land with no 3D landforms)
 * @param broad      how much more finely than the game's its continents and erosion are laid out (against the land's
 *                   height, which is fitted to the planet), so a planet, much smaller than the game's endless world, has a
 *                   few continents; much above 1 and its coasts are cliffs
 * @param climate    how much more finely than the game's its temperature and vegetation are laid out, so a planet has
 *                   several climates (these shape no slopes)
 * @param stretch    how much wider than high its land is, against the game's own (1)
 * @param continents how much more (positive) or less (negative) land than the game's it has: added to its
 *                   continentalness
 * @param landforms  the landforms it has
 */
public record TerrainRecipe(Source source, double strength, double broad, double climate, double stretch, double continents, Set<Landform> landforms) {
	/** Where a world's land's height comes from. */
	public enum Source {
		/** The game's own recipe ({@link VanillaShape}). */
		VANILLA,
		/** The planet's own ({@link PlanetTerrain}'s continents, ranges, dunes and craters). */
		OWN
	}

	/** Landforms a world's recipe can have. */
	public enum Landform {
		/** Stepped tablelands and buttes, their cliffs banded in color: dry worlds. */
		MESAS,
		/** Deep branching canyons cut into high plains. */
		CANYONS,
		/** Tall thin needles of rock: low-gravity worlds. */
		SPIRES,
		/** Dead-flat white plains of salt in the low ground, broken by a few dark hills: dry worlds. */
		SALT_PLAINS,
		/** Ground hollowed through near the sea: arches and stacks along the coasts. */
		ARCHES,
		/** Rocks floating over the land: low-gravity worlds. */
		FLOATING_ROCKS,
		/** Cliffs leaning out over their feet. */
		OVERHANGS,
		/** Round shafts dropping from the surface. */
		SINKHOLES
	}

	/** The game's own overworld, fitted to a planet: Cradle's. */
	public static final TerrainRecipe VANILLA = new TerrainRecipe(Source.VANILLA, 1, 1.25, 4, 1, 0, Set.of());

	/** How much continentalness a world's share of ocean is worth, against Cradle's share: an ocean world's land is in islands. */
	static final double CONTINENTS_PER_SHARE = 0.9;
	/** A planet this big (half-width at 1x) or bigger has the usual pull; a smaller one less, fully low-gravity at {@link #LOW_GRAVITY}. */
	static final double USUAL_GRAVITY = 110, LOW_GRAVITY = 70;

	public TerrainRecipe {
		landforms = landforms.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(landforms));
	}

	/** Whether it has a landform. */
	public boolean has(Landform landform) {
		return landforms.contains(landform);
	}

	/** Whether its ground is in 3D ({@link GroundDensity}). */
	public boolean in3d() {
		return source == Source.VANILLA || strength > 0;
	}

	/**
	 * A body's recipe in a world of these rules, in this galaxy (0 for home's); null for the hand-made ground of the rules
	 * before, and of moons and gas giants.
	 *
	 * @param world the body's traits (without a recipe yet)
	 */
	public static @Nullable TerrainRecipe of(BodySpec body, @Nullable PlanetTraits world, int galaxy, int rules) {
		if (rules < SystemGenerator.RULES_TRAITS || world == null) {
			return null;
		}

		if (body.isCradle()) {
			return VANILLA;
		}

		if (body.kind() != BodySpec.Kind.PLANET || world.giant()) {
			return null;
		}

		long seed = body.seed();
		double low = lowGravity(body);
		Set<Landform> landforms = EnumSet.noneOf(Landform.class);

		if (cradleLike(world)) {
			// The game's own land, more sea or less by its share; on a low-gravity world taller and more 3D.
			double continents = (PlanetTraits.CRADLE_SHARE - world.oceanShare()) * CONTINENTS_PER_SHARE;

			if (low > 0.3) {
				landforms.add(Landform.OVERHANGS);
				landforms.add(Landform.ARCHES);

				if (unit(seed, 1) < low) {
					landforms.add(Landform.FLOATING_ROCKS);
				}
			}

			return new TerrainRecipe(Source.VANILLA, 1 + 1.5 * low, 1.25, 4, 1, continents, landforms);
		}

		// Craters and volcanoes keep their ground as it is (3D noise would blur them); landforms of the land below them still come.
		boolean keeps = world.cratered() || world.has(PlanetTraits.Feature.VOLCANOES);

		if (world.dryness() >= 0.4 && unit(seed, 2) < 0.6) {
			landforms.add(Landform.MESAS);
		}

		if ((world.dryness() >= 0.3 || world.ice() >= 0.3 || !world.hasSeas()) && unit(seed, 3) < 0.45) {
			landforms.add(Landform.CANYONS);
		}

		if ((world.dryness() >= 0.5 || !world.hasSeas() && !world.cratered()) && unit(seed, 4) < 0.5) {
			landforms.add(Landform.SALT_PLAINS);
		}

		if (low >= 0.5 && unit(seed, 5) < 0.7) {
			landforms.add(Landform.SPIRES);
		}

		double strength = 0;

		if (!keeps && low > 0.3) {
			strength = 1 + 1.5 * low;
			landforms.add(Landform.OVERHANGS);

			if (world.hasSeas()) {
				landforms.add(Landform.ARCHES);
			}

			if (unit(seed, 6) < low) {
				landforms.add(Landform.FLOATING_ROCKS);
			}

			if (unit(seed, 7) < 0.5) {
				landforms.add(Landform.SINKHOLES);
			}
		}

		return new TerrainRecipe(Source.OWN, strength, 1.25, 4, 1, 0, landforms);
	}

	/** Whether a world is like Cradle, and has the game's own land: water seas, air to breathe, life, neither frozen nor dry. */
	public static boolean cradleLike(PlanetTraits world) {
		return world.hasWater() && world.air().breathable() && !world.hazy() && !world.lifeless() && !world.frozen() && !world.dry() && !world.giant();
	}

	/** How low a planet's gravity is, 0 for the usual (a planet {@link #USUAL_GRAVITY} or more across at 1x) to 1 (at {@link #LOW_GRAVITY} or less). */
	static double lowGravity(BodySpec body) {
		double size = body.halfWidth() / body.scale();
		return Math.clamp((USUAL_GRAVITY - size) / (USUAL_GRAVITY - LOW_GRAVITY), 0, 1);
	}

	/** A number from 0 to 1 of a body's own, for one choice about its land ({@code which}). */
	private static double unit(long seed, int which) {
		long z = seed * 0xD1B54A32D192ED03L + which * 0x9E3779B97F4A7C15L + 0x7F4A7C15L;
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		z ^= z >>> 31;
		return (z >>> 11) * 0x1.0p-53;
	}
}
