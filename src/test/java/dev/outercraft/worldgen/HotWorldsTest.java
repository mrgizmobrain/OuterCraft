package dev.outercraft.worldgen;

import java.util.Arrays;
import java.util.SplittableRandom;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The hot lifeless worlds: hothouses' lava seas, sulfur crusts and sulfur caves; scorched worlds' craters and metal. */
class HotWorldsTest {
	/** The first planet of a type in the worlds of seeds 0, 1, 2 and so on. */
	private static BodySpec first(PlanetType type) {
		for (long seed = 0; seed < 64; seed++) {
			Universe universe = Universe.forSeed(seed);

			for (BodySpec body : universe.bodies()) {
				if (body.kind() == BodySpec.Kind.PLANET && PlanetType.of(universe, body) == type) {
					return body;
				}
			}
		}

		throw new AssertionError("no " + type + " in 64 worlds");
	}

	/** A hothouse's basins hold lava, about three tenths of its surface; no other type's seas are lava. */
	@Test
	void hothousesHaveSeasOfLava() {
		BodySpec body = first(PlanetType.HOTHOUSE);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		assertTrue(terrain.hasSeas() && terrain.seasAreLava(), body.name() + " should have seas of lava");
		int r = body.halfWidth(), cells = 0, below = 0;

		for (CubeFace face : CubeFace.values()) {
			for (int x = -r; x < r; x += 4) {
				for (int z = -r; z < r; z += 4) {
					cells++;
					below += terrain.groundOffset(face, x, z) < PlanetTerrain.SEA_LEVEL_OFFSET ? 1 : 0;
				}
			}
		}

		System.out.printf("%s: %.3f of the surface under its lava seas%n", body.name(), below / (double) cells);
		assertEquals(0.3, below / (double) cells, 0.08, body.name() + ": share under the lava seas");

		for (PlanetType other : new PlanetType[] {PlanetType.TEMPERATE, PlanetType.OCEAN, PlanetType.DESERT, PlanetType.FROZEN, PlanetType.SCORCHED}) {
			assertFalse(other.hasLavaSeas(), other + " should have no lava seas");
		}

		assertFalse(PlanetTerrain.of(first(PlanetType.SCORCHED)).hasSeas(), "scorched worlds should have no seas at all");
	}

	/**
	 * Under a hothouse, from {@link SulfurCaves#DEPTH} blocks down, most of the ground is the game's
	 * sulfur caves (and the biome says so), its rock banded with sulfur and cinnabar; nearer the
	 * ground, none is.
	 */
	@Test
	void sulfurCavesFillMostOfAHothousesDeepGround() {
		BodySpec body = first(PlanetType.HOTHOUSE);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		PlanetClimate climate = PlanetClimate.of(Universe.layout(), body);
		SulfurCaves sulfur = SulfurCaves.of(body);
		int r = body.halfWidth(), deep = 0, inside = 0, shallowInside = 0, rock = 0, sulfurBands = 0, cinnabar = 0, biomeAgrees = 0;
		SplittableRandom random = new SplittableRandom(7);

		for (int i = 0; i < 20000; i++) {
			int x = random.nextInt(-r + 8, r - 8), z = random.nextInt(-r + 8, r - 8);
			int ground = terrain.groundOffset(CubeFace.POS_Y, x, z);
			int depth = random.nextInt(0, 90);
			int ly = r + ground - 1 - depth;
			boolean in = sulfur.contains(x + 0.5, ly + 0.5, z + 0.5, depth);

			if (depth < SulfurCaves.DEPTH) {
				shallowInside += in ? 1 : 0;
				continue;
			}

			deep++;

			if (!in) {
				continue;
			}

			inside++;
			// The biome is read at the middle of 4-block cells, a little off this cell, so mostly agrees.
			biomeAgrees += climate.biomeAt(x + 0.5, ly + 0.5, z + 0.5) == PlanetBiome.SULFUR_CAVES ? 1 : 0;
			SulfurCaves.Band band = sulfur.band(x, ly, z);
			rock++;
			sulfurBands += band == SulfurCaves.Band.SULFUR ? 1 : 0;
			cinnabar += band == SulfurCaves.Band.CINNABAR ? 1 : 0;
		}

		double share = inside / (double) deep, sulfurShare = sulfurBands / (double) rock, cinnabarShare = cinnabar / (double) rock;
		System.out.printf("%s: sulfur caves %.3f of the deep ground (biome agrees %.3f); their rock %.3f sulfur, %.3f cinnabar%n", body.name(), share,
				biomeAgrees / (double) inside, sulfurShare, cinnabarShare);
		assertEquals(0, shallowInside, "no sulfur caves within " + SulfurCaves.DEPTH + " blocks of the ground");
		assertTrue(share > 0.45 && share < 0.8, "sulfur caves should be most of the deep ground: " + share);
		assertTrue(biomeAgrees / (double) inside > 0.9, "the biome should be the sulfur caves there: " + biomeAgrees / (double) inside);
		assertTrue(sulfurShare > 0.15 && sulfurShare < 0.5, "sulfur bands: " + sulfurShare);
		assertTrue(cinnabarShare > 0.15 && cinnabarShare < 0.5, "cinnabar bands: " + cinnabarShare);
		assertEquals(PlanetBiome.RED_WASTE, climate.biomeAt(0.5, r + terrain.groundOffset(CubeFace.POS_Y, 0, 0) - 3.5, 0.5), "just under the ground is the red waste");
	}

	/** Sulfur crusts a hothouse's ground round its vents (with magma at their middles) and most of its lava seas' shores. */
	@Test
	void sulfurCrustsVentsAndShores() {
		BodySpec body = first(PlanetType.HOTHOUSE);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		SulfurCaves sulfur = SulfurCaves.of(body);
		int r = body.halfWidth(), land = 0, landSulfur = 0, magma = 0, shore = 0, shoreSulfur = 0;

		for (int x = -r; x < r; x++) {
			for (int z = -r; z < r; z++) {
				int ground = terrain.groundOffset(CubeFace.POS_Y, x, z);

				if (ground < PlanetTerrain.SEA_LEVEL_OFFSET) {
					continue;
				}

				SulfurCaves.Crust crust = sulfur.crust(x, r + ground - 1, z, ground);

				if (ground <= PlanetTerrain.SEA_LEVEL_OFFSET + 2) {
					shore++;
					shoreSulfur += crust != null ? 1 : 0;
				} else {
					land++;
					landSulfur += crust == SulfurCaves.Crust.SULFUR ? 1 : 0;
					magma += crust == SulfurCaves.Crust.MAGMA ? 1 : 0;
				}
			}
		}

		double vents = landSulfur / (double) land, glowing = magma / (double) land, shores = shoreSulfur / (double) shore;
		System.out.printf("%s: land crusted %.3f (glowing %.3f), shores %.3f (%d shore columns)%n", body.name(), vents, glowing, shores, shore);
		assertTrue(vents > 0.03 && vents < 0.2, "sulfur round vents: " + vents);
		assertTrue(glowing > 0.002 && glowing < 0.04, "magma at the vents' middles: " + glowing);
		assertTrue(shores > 0.4, "most of the lava seas' shores should be crusted: " + shores);
	}

	/** Scorched worlds keep their craters, whose floors never hold ice, and have smooth plains in their basins. */
	@Test
	void scorchedWorldsAreCratered() {
		BodySpec body = first(PlanetType.SCORCHED);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		assertTrue(terrain.craters() != null, body.name() + " should be cratered");
		MoonGround ground = MoonGround.of(body);
		assertTrue(ground.scorched(), "its crust should be a scorched world's");
		var craters = terrain.craters().craters();
		long complex = craters.stream().filter(CraterField.Crater::complex).count();
		System.out.printf("%s (half-width %d): %d craters, %d complex%n", body.name(), body.halfWidth(), craters.size(), complex);
		assertTrue(craters.size() > 50 && complex > 2, "craters: " + craters.size() + ", complex " + complex);
		assertTrue(craters.stream().noneMatch(ground::icy), "no ice on a scorched world");

		// Some of the surface is smooth plains, out in its basins.
		int r = body.halfWidth(), plains = 0, cells = 0;

		for (CubeFace face : CubeFace.values()) {
			for (int x = -r; x < r; x += 3) {
				for (int z = -r; z < r; z += 3) {
					var s = face.localToBody().apply(new Vector3d(x + 0.5, r, z + 0.5), new Vector3d());
					cells++;
					plains += terrain.sea(s.x, s.y, s.z) > 0.5 ? 1 : 0;
				}
			}
		}

		System.out.printf("Smooth plains: %.3f of its surface%n", plains / (double) cells);
		assertTrue(plains / (double) cells > 0.03 && plains / (double) cells < 0.2, "smooth plains: " + plains / (double) cells);
	}

	/** On a scorched world iron, gold and copper are twice as common as on Cradle, and ancient debris lies deep down; on no other world is there any. */
	@Test
	void scorchedWorldsAreRichInMetal() {
		BodySpec scorched = first(PlanetType.SCORCHED), cradle = Universe.forSeed(0).home();
		int[] rich = ores(scorched), usual = ores(cradle);
		System.out.printf("Ores per kind, scorched %s vs Cradle: %s vs %s%n", scorched.name(), Arrays.toString(rich), Arrays.toString(usual));

		for (PlanetUnderground.Ore metal : new PlanetUnderground.Ore[] {PlanetUnderground.Ore.IRON, PlanetUnderground.Ore.GOLD, PlanetUnderground.Ore.COPPER}) {
			double perCell = rich[metal.ordinal()] / (double) rich[rich.length - 1], cradlePerCell = usual[metal.ordinal()] / (double) usual[usual.length - 1];
			assertTrue(perCell > 1.6 * cradlePerCell, metal + " should be about twice as common: " + perCell + " vs " + cradlePerCell);
		}

		assertTrue(rich[PlanetUnderground.Ore.ANCIENT_DEBRIS.ordinal()] > 0, "a scorched world should have ancient debris");
		assertEquals(0, usual[PlanetUnderground.Ore.ANCIENT_DEBRIS.ordinal()], "Cradle should have none");

		for (PlanetType type : PlanetType.values()) {
			assertEquals(type == PlanetType.SCORCHED || type == PlanetType.GAS_GIANT, PlanetUnderground.chance(PlanetUnderground.Ore.ANCIENT_DEBRIS, type) > 0, type + ": ancient debris");
		}
	}

	/** Ore blobs found down a body's top face, per kind; the last entry is the cells looked at. */
	private static int[] ores(BodySpec body) {
		PlanetUnderground under = new PlanetUnderground(body);
		int r = body.halfWidth(), cells = 0;
		int[] found = new int[PlanetUnderground.Ore.values().length + 1];

		for (int x = -40; x < 40; x++) {
			for (int z = -40; z < 40; z += 2) {
				for (int ly = body.coreHalfWidth() + 2; ly < r - 4; ly++) {
					PlanetUnderground.Ore ore = under.oreAt(x, ly, z, under.depthShare(ly));
					cells++;

					if (ore != null) {
						found[ore.ordinal()]++;

						if (ore == PlanetUnderground.Ore.ANCIENT_DEBRIS) {
							assertTrue(under.depthShare(ly) >= 0.75, "ancient debris only deep down");
						}
					}
				}
			}
		}

		found[found.length - 1] = cells;
		return found;
	}
}
