package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;

/** Phase 8e: how worlds look, by their stars and traits. */
class WorldLookTest {
	private static final long WORLD = 4_242_424L;
	private static final int SYSTEMS = 300;
	/** The game's usual grass. */
	private static final int GRASS = 0x91BD59;

	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Test
	void worldsMadeBeforeAndHomesOwnTwoLookAsTheGamesDo() {
		for (int rules : new int[] {SystemGenerator.RULES_ORIGINAL, SystemGenerator.RULES_SHRINK}) {
			Universe home = Universe.forSeed(WORLD, 1, 1, rules);

			for (int n = 0; n <= 20; n++) {
				Universe system = home.systemFor(n);

				for (BodySpec body : system.bodies()) {
					assertEquals(WorldLook.NATURAL, system.look(body), body.name() + " by rules " + rules);
				}
			}
		}

		Universe now = Universe.forSeed(WORLD, 1, 1, SystemGenerator.RULES_TRAITS);

		for (BodySpec body : now.bodies()) {
			if (body.isCradle() || body.isPebble() || body.isStar()) {
				assertEquals(WorldLook.NATURAL, now.look(body), body.name());
			}
		}
	}

	@Test
	void plantsFollowTheirStarAndEveryPaletteOccurs() {
		plantsAndPalettes(SystemGenerator.RULES_TRAITS, EnumSet.range(WorldLook.Palette.NATURAL, WorldLook.Palette.MUD), 0.3);
		plantsAndPalettes(SystemGenerator.RULES_VARIED, EnumSet.allOf(WorldLook.Palette.class), 0.45);
	}

	/** By these rules exactly these palettes occur, and giants are pale from this cold on. */
	private static void plantsAndPalettes(int rules, Set<WorldLook.Palette> occur, double cold) {
		Universe home = Universe.forSeed(WORLD, 1, 1, rules);
		Map<WorldLook.Palette, Integer> palettes = new EnumMap<>(WorldLook.Palette.class);
		int red = 0, blue = 0;
		double warmest = 0, coldest = 9, warmestLuma = 0, coldestLuma = 0;

		for (int n = 1; n <= SYSTEMS; n++) {
			Universe system = home.systemFor(n);
			Galaxy.Kind kind = system.systemTraits().kind();

			for (BodySpec body : system.bodies()) {
				if (body.isStar()) {
					continue;
				}

				PlanetTraits world = system.traits(body);
				WorldLook look = system.look(body);
				palettes.merge(look.palette(), 1, Integer::sum);

				// Round a red dwarf plants are dark; round a hot white or blue star, pale and bluish.
				if (kind == Galaxy.Kind.RED_DWARF && world.toxicity() == 0 && !world.giant()) {
					int plant = look.plant(GRASS);
					assertTrue(WorldLook.luma(plant) < 0.35, body.name() + " round a red dwarf: plants " + Integer.toHexString(plant));
					red++;
				}

				if ((kind == Galaxy.Kind.BLUE_WHITE || kind == Galaxy.Kind.BLUE_GIANT) && world.toxicity() == 0 && !world.giant()) {
					int plant = look.plant(GRASS);
					assertTrue((plant & 0xFF) > (GRASS & 0xFF) + 30, body.name() + " round a hot star: plants " + Integer.toHexString(plant));
					blue++;
				}

				// Gas giants: dark close in, pale far out.
				if (world.giant()) {
					double l = WorldLook.luma(look.cloud(0xF0F0F0));

					if (world.warmth() > warmest) {
						warmest = world.warmth();
						warmestLuma = l;
					}

					if (world.warmth() < coldest) {
						coldest = world.warmth();
						coldestLuma = l;
					}
				}

				// A world's ground blocks are of its palette.
				if (look.palette() == WorldLook.Palette.BLACK) {
					assertEquals(Blocks.BLACKSTONE, look.swap(Blocks.STONE.defaultBlockState()).getBlock());
				}
			}
		}

		System.out.println("Palettes by rules " + rules + ": " + palettes);
		assertEquals(occur, palettes.keySet(), "palettes by rules " + rules + ": " + palettes);

		assertTrue(red > 0 && blue > 0, red + " round red dwarfs, " + blue + " round hot stars");
		assertTrue(warmest > 0.55 && coldest < cold && warmestLuma < coldestLuma, "the warmest giant (" + warmest + ") " + warmestLuma + ", the coldest (" + coldest + ") " + coldestLuma);
	}

	/** Water's texture tinted as near by (the biome's color leaned to the world's, laid on the texture's gray) comes out as the far ground has it (what is already on it leaned). */
	@Test
	void watersTintIsTheSameNearAndFar() {
		Universe home = Universe.forSeed(WORLD, 1, 1, SystemGenerator.RULES_CURRENT);
		int tinted = 0;

		for (int n = 1; n <= 60; n++) {
			Universe system = home.systemFor(n);

			for (BodySpec body : system.bodies()) {
				WorldLook look = system.look(body);

				for (int tint : new int[] {0x3F76E4, 0x45ADF2, 0x617B64}) {
					int gray = 0xB1B1B1, near = WorldLook.multiplyMix(look.water(tint), gray, 1), far = look.water(WorldLook.multiplyMix(tint, gray, 1), gray);
					tinted += look.water(tint) == tint ? 0 : 1;

					for (int shift = 0; shift <= 16; shift += 8) {
						assertTrue(Math.abs((near >> shift & 0xFF) - (far >> shift & 0xFF)) <= 2, body.name() + ": water " + Integer.toHexString(near) + " near by, " + Integer.toHexString(far) + " from afar");
					}
				}
			}
		}

		assertTrue(tinted > 30, tinted + " waters of another color");
	}

	@Test
	void hueTurnsKeepColorsInRange() {
		for (int rgb : new int[] {GRASS, 0x1E1226, 0xA4CCE6, 0x000000, 0xFFFFFF, 0xFF0000}) {
			for (double turn = -0.5; turn <= 0.5; turn += 0.125) {
				int out = WorldLook.turnHue(rgb, turn);
				assertTrue((out & 0xFF000000) == 0, Integer.toHexString(out));
			}

			assertEquals(rgb, WorldLook.turnHue(rgb, 0) & 0xFFFFFF);
		}
	}
}
