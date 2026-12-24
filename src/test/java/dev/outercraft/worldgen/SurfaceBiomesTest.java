package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;

class SurfaceBiomesTest {
	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	/** The same biomes as the game's own search finds, nearly all without it. */
	@Test
	void theAnswersAreTheGames() {
		Climate.ParameterList<ResourceKey<Biome>> game = MultiNoiseBiomeSourceParameterList.knownPresets().get(MultiNoiseBiomeSourceParameterList.Preset.OVERWORLD);
		SurfaceBiomes<ResourceKey<Biome>> table = new SurfaceBiomes<>(game);
		Random random = new Random(1);
		int places = 200_000, within = 0, known = 0;

		for (int k = 0; k < places; k++) {
			// (As the game's climates are: about 0, now and then beyond the table.)
			float t = value(random), h = value(random), c = value(random), e = value(random), w = value(random);
			within += Math.max(Math.max(Math.abs(t), Math.abs(h)), Math.max(Math.max(Math.abs(c), Math.abs(e)), Math.abs(w))) < 1 ? 1 : 0;
			known += table.known(t, h, c, e, w) != null ? 1 : 0;
			assertEquals(game.findValue(Climate.target(t, h, c, e, 0, w)), table.at(t, h, c, e, w), "at " + t + " " + h + " " + c + " " + e + " " + w);
		}

		System.out.println("Biomes known without the game's search: " + known + " of " + places + ", " + within + " of them within its table");
		assertTrue(known > 0.98 * within, known + " of " + within + " known");
	}

	private static float value(Random random) {
		return (float) Math.clamp(0.45 * random.nextGaussian(), -1.4, 1.4);
	}
}
