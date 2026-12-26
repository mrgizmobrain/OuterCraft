package dev.outercraft.advancement;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;

import dev.outercraft.math.CubeFace;
import dev.outercraft.text.English;
import dev.outercraft.universe.PlanetType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The advancements that lead players through the mod hang together: each on one there is, with its texts, its picture and what it
 * waits for. (One the game cannot read keeps a world from opening, which every test in the game would show; what it reads but
 * nothing ever reaches, only this one would.)
 */
class AdvancementsTest {
	private static final Path PROJECT = Path.of(System.getProperty("outercraft.project"));
	private static final Path DATA = PROJECT.resolve("src/main/resources/data/outercraft/advancement");
	/** Those shown on the advancements screen, by name; not the recipes' unlocks. */
	private static final Map<String, JsonObject> SHOWN = new TreeMap<>();
	private static Map<String, String> texts;

	@BeforeAll
	static void read() throws IOException {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		texts = English.load();

		try (Stream<Path> files = Files.walk(DATA)) {
			for (Path file : files.filter(f -> f.toString().endsWith(".json")).toList()) {
				JsonObject advancement = JsonParser.parseString(Files.readString(file)).getAsJsonObject();

				if (advancement.has("display")) {
					SHOWN.put("outercraft:" + DATA.relativize(file).toString().replace('\\', '/').replace(".json", ""), advancement);
				}
			}
		}

		assertTrue(SHOWN.size() > 30, "the advancements should be found: " + SHOWN.keySet());
	}

	private static JsonObject display(JsonObject advancement) {
		return advancement.getAsJsonObject("display");
	}

	@Test
	void eachLeadsBackToItsTabsFirst() {
		SHOWN.forEach((name, advancement) -> {
			Set<String> before = new HashSet<>();
			String at = name;

			while (SHOWN.get(at).has("parent")) {
				assertTrue(before.add(at), name + " leads round in a circle");
				at = SHOWN.get(at).get("parent").getAsString();
				assertTrue(SHOWN.containsKey(at), name + " hangs on " + at + ", which there is not");
			}

			assertEquals(name.substring(0, name.indexOf('/')) + "/root", at, name + " should be in its own tab");
		});
	}

	@Test
	void eachTabsFirstHasABackgroundAndIsGivenWithoutAWord() {
		SHOWN.forEach((name, advancement) -> {
			JsonObject display = display(advancement);
			assertEquals(!advancement.has("parent"), display.has("background"), name);

			if (display.has("background")) {
				Identifier background = Identifier.parse(display.get("background").getAsString());
				assertTrue(Files.exists(PROJECT.resolve("src/client/resources/assets/" + background.getNamespace() + "/textures/" + background.getPath() + ".png")), name + ": " + background);
				assertEquals(List.of(false, false), List.of(display.get("show_toast").getAsBoolean(), display.get("announce_to_chat").getAsBoolean()), name);
			}
		});
	}

	@Test
	void eachHasItsTextsAndNoneIsLeftOver() {
		Set<String> named = new TreeSet<>(), titles = new HashSet<>();

		SHOWN.forEach((name, advancement) -> {
			for (String part : List.of("title", "description")) {
				String key = display(advancement).getAsJsonObject(part).get("translate").getAsString();
				assertEquals("advancements." + name.replace(':', '.').replace('/', '.') + "." + part, key);
				named.add(key);
			}

			assertTrue(titles.add(texts.get(display(advancement).getAsJsonObject("title").get("translate").getAsString())), name + " should have a title of its own");
		});

		assertEquals(named, texts.keySet().stream().filter(key -> key.startsWith("advancements.")).collect(Collectors.toCollection(TreeSet::new)));
	}

	@Test
	void eachIconIsAnItem() {
		Set<String> own = Set.of("outercraft:thruster", "outercraft:thruster_pack");

		SHOWN.forEach((name, advancement) -> {
			String icon = display(advancement).getAsJsonObject("icon").get("id").getAsString();
			assertTrue(own.contains(icon) || BuiltInRegistries.ITEM.containsKey(Identifier.parse(icon)), name + ": " + icon);
		});
	}

	@Test
	void everyMilestoneIsWaitedForAndEveryOneWaitedForIsKnown() {
		Set<Milestone> waitedFor = EnumSet.noneOf(Milestone.class);

		SHOWN.forEach((name, advancement) -> {
			for (Map.Entry<String, JsonElement> criterion : advancement.getAsJsonObject("criteria").entrySet()) {
				JsonObject what = criterion.getValue().getAsJsonObject();
				Identifier trigger = Identifier.parse(what.get("trigger").getAsString());

				if (trigger.toString().equals("outercraft:milestone")) {
					Milestone milestone = MilestoneTrigger.MILESTONE.codec().parse(JsonOps.INSTANCE, what.get("conditions")).getOrThrow(error -> new AssertionError(name + ": " + error)).milestone();
					assertEquals(milestone.getSerializedName(), criterion.getKey(), name);
					waitedFor.add(milestone);
				} else {
					assertTrue(BuiltInRegistries.TRIGGER_TYPES.containsKey(trigger), name + ": " + trigger);
				}
			}
		});

		assertEquals(EnumSet.allOf(Milestone.class), waitedFor);
	}

	/** With the mod installed its items can be had in any world, but its advancements are only about OuterCraft's. */
	@Test
	void thoseForHavingAnItemAreOnlyForOuterCraftWorlds() {
		SHOWN.forEach((name, advancement) -> advancement.getAsJsonObject("criteria").entrySet().forEach(criterion -> {
			JsonObject what = criterion.getValue().getAsJsonObject();

			if (what.get("trigger").getAsString().equals("minecraft:inventory_changed")) {
				assertEquals("outercraft:in_outercraft_world", what.getAsJsonObject("conditions").getAsJsonObject("player").get("type").getAsString(), name);
			}
		}));
	}

	@Test
	void everySideAndEveryKindOfPlanetHasAMilestoneOfItsOwn() {
		for (CubeFace face : CubeFace.ALL) {
			assertEquals(face.friendlyName() + "_side", Milestone.side(face).getSerializedName());
		}

		List<Milestone> planets = Arrays.stream(PlanetType.values()).map(Milestone::planet).filter(Objects::nonNull).toList();
		assertEquals(7, planets.size());
		assertEquals(7, Set.copyOf(planets).size());
	}
}
