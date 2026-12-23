package dev.outercraft.worldgen;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.WorldScale;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The OuterCraft world type's preset file is all a new singleplayer world is made from, unless its player customizes it: so
 * it must say the rules, layout and size of now itself. (It said Phase 6's until 2026-12-22, so such worlds had none of
 * Phase 8's planets, and were taken for old ones.) Raise its numbers with {@link SystemGenerator#RULES_CURRENT} and
 * {@link UniverseChunkGenerator#LAYOUT_CURRENT}.
 */
class WorldPresetTest {
	@Test
	void newWorldsAreMadeByTheRulesOfNow() throws IOException {
		JsonObject universe;

		try (Reader in = new InputStreamReader(Objects.requireNonNull(WorldPresetTest.class.getResourceAsStream("/data/outercraft/worldgen/world_preset/universe.json")),
				StandardCharsets.UTF_8)) {
			universe = JsonParser.parseReader(in).getAsJsonObject().getAsJsonObject("dimensions").getAsJsonObject("minecraft:overworld");
		}

		JsonObject generator = universe.getAsJsonObject("generator");
		assertEquals(WorldScale.DEFAULT, generator.get("scale").getAsDouble(), "the usual size");
		assertEquals("outercraft:" + WorldScale.band(WorldScale.DEFAULT).id(), universe.get("type").getAsString(), "a dimension tall enough for it");
		assertEquals(SystemGenerator.RULES_CURRENT, generator.has("rules") ? generator.get("rules").getAsInt() : SystemGenerator.RULES_ORIGINAL, "the rules of now");
		assertEquals(UniverseChunkGenerator.LAYOUT_CURRENT, generator.has("layout") ? generator.get("layout").getAsInt() : UniverseChunkGenerator.LAYOUT_QUARTERS, "the layout of now");
	}
}
