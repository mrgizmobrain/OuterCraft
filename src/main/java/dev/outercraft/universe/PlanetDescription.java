package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import dev.outercraft.worldgen.TerrainRecipe;

/**
 * A world described in words from its traits (Phase 8d): what it is in a phrase ("a half-frozen ocean world"), and in
 * a sentence what is on it ("Thin air; seas a third of it, ice caps; rich in metals."). Worlds made by the generator
 * fall between the named types; these say how.
 *
 * <p>Pure, safe from any thread.
 */
public final class PlanetDescription {
	private PlanetDescription() {
	}

	/** Below these, a trait goes unsaid; above the second it is said strongly. */
	static final double SOME = 0.2, MUCH = 0.5;

	/** What it is in a phrase, with its article: "a dry, half-frozen temperate world", "a lightly toxic desert world". */
	public static String phrase(PlanetTraits world) {
		PlanetType type = world.type();
		List<String> words = new ArrayList<>();

		if (world.toxicity() > 0 && world.air() != PlanetType.Air.TOXIC && !world.giant()) {
			words.add(world.toxicity() < 0.1 ? "lightly toxic" : "toxic");
		}

		if (world.dryness() >= SOME && type != PlanetType.DESERT && type != PlanetType.SCORCHED && !world.giant()) {
			words.add(world.dryness() >= MUCH ? "parched" : "dry");
		}

		if (world.ice() >= SOME && type != PlanetType.FROZEN && type != PlanetType.ICY_MOON && !world.giant()) {
			words.add(world.ice() >= MUCH ? "frozen" : "half-frozen");
		}

		if (world.volcanism() >= MUCH && type != PlanetType.HOTHOUSE && type != PlanetType.VOLCANIC_MOON && !world.giant()) {
			words.add("volcanic");
		}

		if (world.oceanShare() >= 0.6 && world.hasWater() && type != PlanetType.OCEAN) {
			words.add("watery");
		}

		if (world.has(PlanetTraits.Feature.HOLLOW)) {
			words.add("hollow");
		}

		if (world.has(PlanetTraits.Feature.FUNGAL)) {
			words.add("fungal");
		}

		String noun = type.friendlyName(), all = words.isEmpty() ? noun : String.join(", ", words) + " " + noun;

		if (world.has(PlanetTraits.Feature.LOCKED)) {
			all += " locked to its star";
		}
		return ("aeiou".indexOf(all.charAt(0)) >= 0 ? "an " : "a ") + all;
	}

	/** What is on it in a sentence: its seas and ice, its life, its ground's shapes and its metals. */
	public static String sentence(PlanetTraits world) {
		List<String> parts = new ArrayList<>();

		if (world.giant()) {
			return "";
		}

		if (world.hasLavaSeas()) {
			parts.add("seas of lava over " + share(world.oceanShare()));
		} else if (world.hasWater()) {
			parts.add(world.oceanWorld() ? "nearly all deep sea" : "seas over " + share(world.oceanShare()));
		} else {
			parts.add("no seas");
		}

		if (world.ice() >= MUCH) {
			parts.add("ice over most of it");
		} else if (world.ice() >= SOME) {
			parts.add("broad ice caps");
		}

		if (world.has(PlanetTraits.Feature.LOCKED)) {
			parts.add("endless day on one side, endless night on the other");
		}

		if (world.has(PlanetTraits.Feature.HOLLOW)) {
			parts.add("a thin crust over vast lit caverns, green with life");
		} else if (world.lifeless()) {
			parts.add(world.livesBelow() ? "life only deep below" : "nothing living");
		} else {
			parts.add((world.life() >= 1.2 ? "rich life" : world.life() >= 0.8 ? "life" : "thin life") + (world.has(PlanetTraits.Feature.FUNGAL) ? ", giant fungi for trees" : ""));
		}

		TerrainRecipe recipe = world.terrain();

		if (recipe != null && recipe.variety() != null && world.frozen()) {
			switch (recipe.variety().frost()) {
				case GLACIER -> parts.add("glaciers of blue ice");
				case TAR -> parts.add("a red-brown crust of tar");
				case SOOT -> parts.add("black rock under thin snow");
				case SNOW -> {
				}
			}
		}

		if (recipe != null && !recipe.landforms().isEmpty()) {
			parts.add(landforms(recipe));
		}

		if (world.volcanism() >= MUCH) {
			parts.add("restless volcanoes");
		}

		parts.add(world.metals() >= 1.4 ? "rich in metals" : world.metals() <= 0.6 ? "poor in metals" : "middling in metals");

		if (world.has(PlanetTraits.Feature.CRYSTALS)) {
			parts.add("fields of crystal");
		}
		String all = String.join("; ", parts);
		return Character.toUpperCase(all.charAt(0)) + all.substring(1) + ".";
	}

	/** Its traits, one to a line, for testing ({@code /oc planet traits}). */
	public static List<String> lines(PlanetTraits world) {
		List<String> lines = new ArrayList<>();
		lines.add(phrase(world) + " (" + world.type().name().toLowerCase(Locale.ROOT) + ")");
		lines.add(String.format(Locale.ROOT, "warmth %.2f, air %s (density %.2f, toxicity %.2f)", world.warmth(), world.air().name().toLowerCase(Locale.ROOT),
				world.airDensity(), world.toxicity()));
		lines.add(String.format(Locale.ROOT, "seas %s over %.0f%%, ice %.2f, dryness %.2f", world.sea().name().toLowerCase(Locale.ROOT), 100 * world.oceanShare(),
				world.ice(), world.dryness()));
		lines.add(String.format(Locale.ROOT, "volcanism %.2f, metals %.2f, life %.2f (below %.2f)", world.volcanism(), world.metals(), world.life(), world.lifeBelow()));
		lines.add("features: " + (world.features().isEmpty() ? "none" : String.join(", ", world.features().stream().map(f -> f.name().toLowerCase(Locale.ROOT)).toList())));
		TerrainRecipe recipe = world.terrain();
		lines.add(recipe == null ? "ground: hand-made"
				: String.format(Locale.ROOT, "ground: %s's, 3D strength %.2f, continents %+.2f%s", recipe.source() == TerrainRecipe.Source.VANILLA ? "the game" : "its own",
						recipe.in3d() ? recipe.strength() : 0, recipe.continents(), recipe.landforms().isEmpty() ? "" : "; " + landforms(recipe)));

		if (recipe != null && recipe.variety() != null) {
			TerrainRecipe.Variety variety = recipe.variety();
			lines.add(recipe.source() == TerrainRecipe.Source.VANILLA
					? String.format(Locale.ROOT, "variety: rugged %+.2f, warmer %+.2f, wetter %+.2f, broad %.2f, stretch %.2f, climate %.1f", variety.rugged(), variety.warmer(),
							variety.wetter(), recipe.broad(), recipe.stretch(), recipe.climate())
					: String.format(Locale.ROOT, "variety: relief %.2f, continents %.2f as far apart%s", variety.relief(), variety.spacing(),
							world.frozen() ? ", ground of " + variety.frost().name().toLowerCase(Locale.ROOT) : ""));
		}

		return lines;
	}

	private static String share(double share) {
		return share >= 0.7 ? "most of it" : share >= 0.45 ? "half of it" : share >= 0.25 ? "a third of it" : share >= 0.1 ? "a little of it" : "hardly any of it";
	}

	private static String landforms(TerrainRecipe recipe) {
		List<String> names = new ArrayList<>();

		for (TerrainRecipe.Landform landform : recipe.landforms()) {
			names.add(switch (landform) {
				case MESAS -> "terraced mesas";
				case CANYONS -> "canyons";
				case SPIRES -> "spires of rock";
				case SALT_PLAINS -> "salt plains";
				case ARCHES -> "sea arches";
				case FLOATING_ROCKS -> "floating rocks";
				case OVERHANGS -> "overhanging cliffs";
				case SINKHOLES -> "sinkholes";
				case RIFT -> "a great rift";
				case BASIN -> "the scar of a great impact";
				case GREAT_PEAK -> "one mountain over all others";
				case KARST -> "towers of rock";
				case ATOLLS -> "atolls";
				case TERRACES -> "land in broad steps";
				case LABYRINTH -> "a maze of narrow valleys";
				case YARDANGS -> "ridges carved by the wind";
				case CREVASSES -> "deep cracks in the ice";
				case ICE_CELLS -> "plains of ice in cells";
				case COLUMNS -> "columns of basalt";
			});
		}

		return names.size() == 1 ? names.getFirst() : String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.getLast();
	}
}
