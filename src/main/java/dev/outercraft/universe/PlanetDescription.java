package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.network.chat.Component;

import dev.outercraft.text.Words;
import dev.outercraft.worldgen.TerrainRecipe;

/**
 * A world described in words from its traits (Phase 8d): what it is in a phrase ("half-frozen ocean world"), and in
 * sentences what is on it ("Seas over half of it. Broad ice caps. Rich in metals."). Worlds made by the generator fall
 * between the named types; these say how.
 *
 * <p>Pure, safe from any thread.
 */
public final class PlanetDescription {
	private PlanetDescription() {
	}

	/** Below these, a trait goes unsaid; above the second it is said strongly. */
	static final double SOME = 0.2, MUCH = 0.5;

	/** What it is in a phrase: "dry, half-frozen temperate world", "lightly toxic desert world". */
	public static Component phrase(PlanetTraits world) {
		PlanetType type = world.type();
		List<Component> words = new ArrayList<>();

		if (world.toxicity() > 0 && world.air() != PlanetType.Air.TOXIC && !world.giant()) {
			words.add(is(world.toxicity() < 0.1 ? "lightly_toxic" : "toxic"));
		}

		if (world.dryness() >= SOME && type != PlanetType.DESERT && type != PlanetType.SCORCHED && !world.giant()) {
			words.add(is(world.dryness() >= MUCH ? "parched" : "dry"));
		}

		if (world.ice() >= SOME && type != PlanetType.FROZEN && type != PlanetType.ICY_MOON && !world.giant()) {
			words.add(is(world.ice() >= MUCH ? "frozen" : "half_frozen"));
		}

		if (world.volcanism() >= MUCH && type != PlanetType.HOTHOUSE && type != PlanetType.VOLCANIC_MOON && !world.giant()) {
			words.add(is("volcanic"));
		}

		if (world.oceanShare() >= 0.6 && world.hasWater() && type != PlanetType.OCEAN) {
			words.add(is("watery"));
		}

		if (world.has(PlanetTraits.Feature.HOLLOW)) {
			words.add(is("hollow"));
		}

		if (world.has(PlanetTraits.Feature.FUNGAL)) {
			words.add(is("fungal"));
		}

		Component noun = Words.world(type), all = words.isEmpty() ? noun : Component.translatable("outercraft.world.described", Words.commas(words), noun);
		return world.has(PlanetTraits.Feature.LOCKED) ? Component.translatable("outercraft.world.locked", all) : all;
	}

	/** What is on it, in sentences: its seas and ice, its life, its ground's shapes and its metals. Nothing for a giant. */
	public static Component sentences(PlanetTraits world) {
		if (world.giant()) {
			return Component.empty();
		}

		List<Component> sentences = new ArrayList<>();

		if (world.hasLavaSeas()) {
			sentences.add(has("lava_seas", share(world.oceanShare())));
		} else if (world.hasWater()) {
			sentences.add(world.oceanWorld() ? has("deep_sea") : has("seas", share(world.oceanShare())));
		} else {
			sentences.add(has("no_seas"));
		}

		if (world.ice() >= MUCH) {
			sentences.add(has("ice"));
		} else if (world.ice() >= SOME) {
			sentences.add(has("ice_caps"));
		}

		if (world.has(PlanetTraits.Feature.LOCKED)) {
			sentences.add(has("endless_day"));
		}

		if (world.has(PlanetTraits.Feature.HOLLOW)) {
			sentences.add(has("caverns"));
		} else if (world.lifeless()) {
			sentences.add(has(world.livesBelow() ? "life_below" : "no_life"));
		} else {
			sentences.add(has(world.life() >= 1.2 ? "rich_life" : world.life() >= 0.8 ? "life" : "thin_life"));

			if (world.has(PlanetTraits.Feature.FUNGAL)) {
				sentences.add(has("fungi"));
			}
		}

		TerrainRecipe recipe = world.terrain();

		if (recipe != null && recipe.variety() != null && world.frozen() && recipe.variety().frost() != TerrainRecipe.Frost.SNOW) {
			sentences.add(has("frost." + recipe.variety().frost().name().toLowerCase(Locale.ROOT)));
		}

		if (recipe != null && !recipe.landforms().isEmpty()) {
			sentences.add(has("land", landforms(recipe)));
		}

		if (world.volcanism() >= MUCH) {
			sentences.add(has("volcanoes"));
		}

		sentences.add(has(world.metals() >= 1.4 ? "rich_in_metals" : world.metals() <= 0.6 ? "poor_in_metals" : "metals"));

		if (world.has(PlanetTraits.Feature.CRYSTALS)) {
			sentences.add(has("crystals"));
		}

		return Words.sentences(sentences.toArray(Component[]::new));
	}

	/** Its traits, one to a line, for testing ({@code /oc planet traits}): a diagnostic, so in English. */
	public static List<String> lines(PlanetTraits world) {
		List<String> lines = new ArrayList<>();
		lines.add(phrase(world).getString() + " (" + world.type().name().toLowerCase(Locale.ROOT) + ")");
		lines.add(String.format(Locale.ROOT, "warmth %.2f, air %s (density %.2f, toxicity %.2f)", world.warmth(), world.air().name().toLowerCase(Locale.ROOT),
				world.airDensity(), world.toxicity()));
		lines.add(String.format(Locale.ROOT, "seas %s over %.0f%%, ice %.2f, dryness %.2f", world.sea().name().toLowerCase(Locale.ROOT), 100 * world.oceanShare(),
				world.ice(), world.dryness()));
		lines.add(String.format(Locale.ROOT, "volcanism %.2f, metals %.2f, life %.2f (below %.2f)", world.volcanism(), world.metals(), world.life(), world.lifeBelow()));
		lines.add("features: " + (world.features().isEmpty() ? "none" : String.join(", ", world.features().stream().map(f -> f.name().toLowerCase(Locale.ROOT)).toList())));
		TerrainRecipe recipe = world.terrain();
		lines.add(recipe == null ? "ground: hand-made"
				: String.format(Locale.ROOT, "ground: %s's, 3D strength %.2f, continents %+.2f%s", recipe.source() == TerrainRecipe.Source.VANILLA ? "the game" : "its own",
						recipe.in3d() ? recipe.strength() : 0, recipe.continents(), recipe.landforms().isEmpty() ? "" : "; " + landforms(recipe).getString()));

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

	/** A word before the kind of world. */
	private static Component is(String what) {
		return Component.translatable("outercraft.world.is." + what);
	}

	/** A sentence about what is on it. */
	private static Component has(String what, Object... args) {
		return Component.translatable("outercraft.world.has." + what, args);
	}

	private static Component share(double share) {
		return Component.translatable("outercraft.world.share." + (share >= 0.7 ? "most" : share >= 0.45 ? "half" : share >= 0.25 ? "third" : share >= 0.1 ? "little" : "hardly"));
	}

	private static Component landforms(TerrainRecipe recipe) {
		return Words.list(recipe.landforms().stream().map(landform -> landform(landform)).toList());
	}

	/** What a landform is called: "terraced mesas", "a great rift". */
	public static Component landform(TerrainRecipe.Landform landform) {
		return Component.translatable("outercraft.landform." + landform.name().toLowerCase(Locale.ROOT));
	}
}
