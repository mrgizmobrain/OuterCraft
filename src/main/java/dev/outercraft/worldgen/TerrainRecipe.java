package dev.outercraft.worldgen;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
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
 * @param variety    what sets its land apart from other worlds' of its kind, since {@link SystemGenerator#RULES_VARIED}; null for
 *                   Cradle's and for worlds made before
 */
public record TerrainRecipe(Source source, double strength, double broad, double climate, double stretch, double continents, Set<Landform> landforms,
		@Nullable Variety variety) {
	/**
	 * What sets a world's land apart from other worlds' of its kind.
	 *
	 * @param relief  how high its own land's hills and ranges stand, against the usual (1)
	 * @param spacing how far apart its own land's continents are, against the usual (1)
	 * @param rugged  how much more mountainous than the game's its land is (or flatter, negative): taken from its erosion
	 * @param warmer  how much warmer than the game's its climate is (or colder): added to its temperature
	 * @param wetter  how much wetter than the game's its climate is (or drier): added to its vegetation
	 * @param frost   what a frozen world's ground is
	 * @param layered whether that lies in patches, and in layers on crags (since {@link SystemGenerator#RULES_LAYERED})
	 */
	public record Variety(double relief, double spacing, double rugged, double warmer, double wetter, Frost frost, boolean layered) {
	}

	/** What a frozen world's ground is. */
	public enum Frost {
		/** Snow, scoured to ice in patches: all of them before. */
		SNOW,
		/** Bare blue ice, snow lying on it in drifts. */
		GLACIER,
		/** A red-brown crust, as starlight makes of the ices of far-off worlds, its heights white. */
		TAR,
		/** Black rock, snow only in its hollows. */
		SOOT
	}

	/** Without anything that sets it apart. */
	public TerrainRecipe(Source source, double strength, double broad, double climate, double stretch, double continents, Set<Landform> landforms) {
		this(source, strength, broad, climate, stretch, continents, landforms, null);
	}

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
		SINKHOLES,
		// Since RULES_VARIED ({@link Landforms}): one or more of them give each world a face of its own.
		/** One great rift, a third of the way round the world or more, its walls in steps. */
		RIFT,
		/** The scar of one great impact: a round plain (a round sea, where there are seas) in a ring of mountains, a peak in its middle. */
		BASIN,
		/** One mountain over all others, its foot half a face wide. */
		GREAT_PEAK,
		/** Steep towers of rock with flat green tops: wet worlds. */
		KARST,
		/** Rings of sand in the open sea, a lagoon in each: ocean worlds. */
		ATOLLS,
		/** Land in broad steps. */
		TERRACES,
		/** Tablelands cut up by a maze of narrow valleys. */
		LABYRINTH,
		/** Long low ridges side by side, carved by the wind: dry worlds. */
		YARDANGS,
		/** Deep cracks in fields of ice: frozen worlds. */
		CREVASSES,
		/** Plains of ice in many-sided cells, a trough round each: frozen worlds. */
		ICE_CELLS,
		/** Ground in many-sided columns of basalt, one a step higher than the next: volcanic and scorched worlds. */
		COLUMNS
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

		if (rules >= SystemGenerator.RULES_VARIED) {
			return varied(body, world, rules >= SystemGenerator.RULES_LAYERED);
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

	/** How likely a world has a landform that stands out, a second and a third. */
	private static final double[] LIKELY = {0.92, 0.5, 0.2};
	/** The same on a world like Cradle, whose land is the game's. */
	private static final double[] LIKELY_CRADLE_LIKE = {0.6, 0.15};

	/** A planet's recipe since {@link SystemGenerator#RULES_VARIED}: its land's numbers by its seed, its climate by its warmth, and a few landforms that suit it. */
	private static TerrainRecipe varied(BodySpec body, PlanetTraits world, boolean layered) {
		long seed = body.seed();
		double low = lowGravity(body);
		Map<Landform, Double> suits = new EnumMap<>(Landform.class);

		if (cradleLike(world)) {
			double continents = (PlanetTraits.CRADLE_SHARE - world.oceanShare()) * CONTINENTS_PER_SHARE;
			double warmer = Math.clamp(1.6 * (world.warmth() - 1), -0.45, 0.45) + 0.2 * (unit(seed, 15) - 0.5), wetter = 0.8 * (unit(seed, 16) - 0.5) - 0.5 * world.dryness();
			Variety variety = new Variety(1, 1, 0.55 * (unit(seed, 14) - 0.45), warmer, wetter, Frost.SNOW, layered);
			suits.put(Landform.KARST, wetter > 0 ? 3.0 : 0.7);
			suits.put(Landform.RIFT, 1.5);
			suits.put(Landform.BASIN, 1.5);
			suits.put(Landform.GREAT_PEAK, 1.8);
			suits.put(Landform.ATOLLS, world.oceanShare() > 0.5 ? 5.0 : 0.3);
			Set<Landform> landforms = chosen(suits, seed, LIKELY_CRADLE_LIKE);
			boolean hangs = low > 0.3 || unit(seed, 17) < 0.2;

			if (hangs) {
				landforms.add(Landform.OVERHANGS);
			}

			if (hangs && unit(seed, 18) < 0.5) {
				landforms.add(Landform.ARCHES);
			}

			if (unit(seed, 1) < 0.6 * low) {
				landforms.add(Landform.FLOATING_ROCKS);
			}

			return new TerrainRecipe(Source.VANILLA, 0.7 + 0.8 * unit(seed, 13) + 1.3 * low, 0.9 + 0.7 * unit(seed, 10), 2.6 + 3.2 * unit(seed, 11), 0.8 + 0.6 * unit(seed, 12), continents,
					landforms, variety);
		}

		boolean keeps = world.cratered() || world.has(PlanetTraits.Feature.VOLCANOES), dry = world.dryness() >= 0.4, frozen = world.ice() >= 0.4;
		Frost frost = !world.frozen() ? Frost.SNOW : frost(world.warmth(), unit(seed, 20));
		Variety variety = new Variety(0.6 + 0.65 * unit(seed, 13), 0.65 + 1.2 * unit(seed, 14), 0, 0, 0, frost, layered);
		suits.put(Landform.RIFT, 2.0);
		suits.put(Landform.BASIN, world.cratered() ? 2.5 : 1.5);
		suits.put(Landform.GREAT_PEAK, keeps ? 0.6 : 1.6);
		suits.put(Landform.TERRACES, 1.0);
		suits.put(Landform.LABYRINTH, frost == Frost.TAR ? 3.0 : dry ? 1.6 : 0.8);
		suits.put(Landform.CANYONS, dry || !world.hasSeas() ? 1.6 : 0.6);

		if (dry) {
			suits.put(Landform.MESAS, 2.4);
			suits.put(Landform.YARDANGS, 2.0);
		}

		if (dry || !world.hasSeas()) {
			suits.put(Landform.SALT_PLAINS, 1.5);
		}

		if (frozen) {
			suits.put(Landform.CREVASSES, frost == Frost.GLACIER ? 4.0 : 2.0);
			suits.put(Landform.ICE_CELLS, frost == Frost.SOOT ? 1.0 : 2.5);
		}

		if (keeps || world.volcanism() >= 0.3) {
			suits.put(Landform.COLUMNS, 2.5);
		}

		if (low >= 0.3) {
			suits.put(Landform.SPIRES, 1.6);
		}

		Set<Landform> landforms = chosen(suits, seed, LIKELY);
		double strength = 0;

		// A light world's land in 3D: one or two shapes of it, not all.
		if (!keeps && low > 0.3) {
			Map<Landform, Double> light = new EnumMap<>(Landform.class);
			light.put(Landform.OVERHANGS, 2.0);
			light.put(Landform.FLOATING_ROCKS, 2 * low);
			light.put(Landform.SINKHOLES, 1.0);

			if (world.hasSeas()) {
				light.put(Landform.ARCHES, 1.5);
			}

			Set<Landform> hangs = chosen(light, seed ^ 0x3D, new double[] {0.8, 0.45});
			landforms.addAll(hangs);
			strength = hangs.isEmpty() ? 0 : hangs.contains(Landform.OVERHANGS) ? 1 + 1.5 * low : 0.5;
		}

		return new TerrainRecipe(Source.OWN, strength, 1.25, 4, 1, 0, landforms, variety);
	}

	/** What a frozen world's ground is, by how warm it is and a roll of its own: the farther out, the oftener dark with tar. */
	private static Frost frost(double warmth, double roll) {
		double tar = warmth < 0.5 ? 0.35 : 0.12, glacier = 0.28, soot = 0.17;
		return roll < tar ? Frost.TAR : roll < tar + glacier ? Frost.GLACIER : roll < tar + glacier + soot ? Frost.SOOT : Frost.SNOW;
	}

	/** Landforms drawn from those that suit a world, each as likely as it is suited: a first, a second and so on, each this likely if there was one before. */
	private static Set<Landform> chosen(Map<Landform, Double> suits, long seed, double[] likely) {
		Set<Landform> landforms = EnumSet.noneOf(Landform.class);

		for (int k = 0; k < likely.length && !suits.isEmpty() && unit(seed, 30 + 2 * k) < likely[k]; k++) {
			double total = suits.values().stream().mapToDouble(Double::doubleValue).sum(), roll = unit(seed, 31 + 2 * k) * total;
			Landform one = null;

			for (Map.Entry<Landform, Double> entry : suits.entrySet()) {
				one = entry.getKey();
				roll -= entry.getValue();

				if (roll < 0) {
					break;
				}
			}

			landforms.add(one);
			suits.remove(one);
		}

		return landforms;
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
