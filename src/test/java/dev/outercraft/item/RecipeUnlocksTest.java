package dev.outercraft.item;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.outercraft.physics.ThrusterPush;

/** Every recipe turns up in the recipe book: some advancement unlocks it (the tier IV Thruster's was left out until 2026-12-24). */
class RecipeUnlocksTest {
	private static final Path DATA = Path.of(System.getProperty("outercraft.project"), "src/main/resources/data/outercraft");
	/** Stands for any Thruster and any fuel, so the book cannot show it: it has recipes of its own for that. */
	private static final Set<String> NOT_IN_THE_BOOK = Set.of("outercraft:thruster_refuel");

	@Test
	void everyRecipeIsUnlockedByAnAdvancement() throws IOException {
		Set<String> recipes = new TreeSet<>(), unlocked = new TreeSet<>();

		try (Stream<Path> files = Files.list(DATA.resolve("recipe"))) {
			files.forEach(file -> recipes.add("outercraft:" + file.getFileName().toString().replace(".json", "")));
		}

		try (Stream<Path> files = Files.walk(DATA.resolve("advancement"))) {
			for (Path file : files.filter(f -> f.toString().endsWith(".json")).toList()) {
				JsonObject rewards = JsonParser.parseString(Files.readString(file)).getAsJsonObject().getAsJsonObject("rewards");

				if (rewards != null && rewards.has("recipes")) {
					for (JsonElement recipe : rewards.getAsJsonArray("recipes")) {
						unlocked.add(recipe.getAsString());
					}
				}
			}
		}

		assertFalse(recipes.isEmpty());
		recipes.removeAll(NOT_IN_THE_BOOK);
		assertEquals(recipes, unlocked);
	}

	/** Having one tier shows how to make the next, so that the book leads on from each to the one after. */
	@Test
	void eachTierOfThrusterUnlocksTheNext() throws IOException {
		for (int tier = 2; tier <= ThrusterPush.MAX_TIER; tier++) {
			JsonObject criteria = JsonParser.parseString(Files.readString(DATA.resolve("advancement/recipes/tools/thruster_tier_" + tier + ".json"))).getAsJsonObject()
					.getAsJsonObject("criteria");
			JsonObject item = criteria.getAsJsonObject("has_thruster_" + (tier - 1)).getAsJsonObject("conditions").getAsJsonArray("items").get(0).getAsJsonObject();
			assertEquals("outercraft:thruster", item.get("items").getAsString());
			assertEquals(tier - 1, item.getAsJsonObject("components").get("outercraft:thrust").getAsInt());
		}
	}
}
