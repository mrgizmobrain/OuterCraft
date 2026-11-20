package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;

class PlanetClimateTest {
	/** How much of a body's surface each biome covers. */
	private static Map<PlanetBiome, Double> census(Universe universe, BodySpec body) {
		PlanetClimate climate = PlanetClimate.of(universe, body);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		Map<PlanetBiome, Double> share = new EnumMap<>(PlanetBiome.class);
		int r = body.halfWidth(), step = Math.max(1, r / 32), count = 0;

		for (CubeFace face : CubeFace.values()) {
			for (int x = -r; x < r; x += step) {
				for (int z = -r; z < r; z += step) {
					share.merge(climate.surfaceBiome(face, x, z, terrain.groundOffset(face, x, z)), 1.0, Double::sum);
					count++;
				}
			}
		}

		int total = count;
		share.replaceAll((biome, n) -> n / total);
		return share;
	}

	@Test
	void theHomePlanetHasManyBiomes() {
		for (long seed : new long[] {0, 1, 42, 20261117L}) {
			Universe universe = Universe.forSeed(seed);
			Map<PlanetBiome, Double> share = census(universe, universe.home());
			System.out.println("Cradle, seed " + seed + ": " + share);
			long common = share.values().stream().filter(s -> s > 0.03).count();
			assertTrue(common >= 5, "seed " + seed + ": only " + common + " biomes cover more than 3% of the home planet: " + share);
			assertTrue(share.values().stream().allMatch(s -> s < 0.45), "seed " + seed + ": one biome covers almost half the home planet: " + share);
		}
	}

	@Test
	void innerPlanetsAreHotAndOuterOnesCold() {
		for (long seed = 0; seed < 12; seed++) {
			Universe universe = Universe.forSeed(seed);

			for (BodySpec body : universe.bodies()) {
				if (body.kind() != BodySpec.Kind.PLANET || body.index() == SystemGenerator.HOME) {
					continue;
				}

				Map<PlanetBiome, Double> share = census(universe, body);
				double distance = body.orbit().semiMajorAxis();
				double hot = share.getOrDefault(PlanetBiome.DESERT, 0.0) + share.getOrDefault(PlanetBiome.BADLANDS, 0.0) + share.getOrDefault(PlanetBiome.SAVANNA, 0.0)
						+ share.getOrDefault(PlanetBiome.JUNGLE, 0.0) + share.getOrDefault(PlanetBiome.SPARSE_JUNGLE, 0.0) + share.getOrDefault(PlanetBiome.WARM_OCEAN, 0.0)
						+ share.getOrDefault(PlanetBiome.LUKEWARM_OCEAN, 0.0) + share.getOrDefault(PlanetBiome.SUNFLOWER_PLAINS, 0.0);
				double cold = share.getOrDefault(PlanetBiome.SNOWY_PLAINS, 0.0) + share.getOrDefault(PlanetBiome.SNOWY_TAIGA, 0.0) + share.getOrDefault(PlanetBiome.ICE_SPIKES, 0.0)
						+ share.getOrDefault(PlanetBiome.SNOWY_SLOPES, 0.0) + share.getOrDefault(PlanetBiome.FROZEN_OCEAN, 0.0) + share.getOrDefault(PlanetBiome.TAIGA, 0.0)
						+ share.getOrDefault(PlanetBiome.OLD_GROWTH_SPRUCE_TAIGA, 0.0) + share.getOrDefault(PlanetBiome.COLD_OCEAN, 0.0);

				if (distance < 0.6 * dev.outercraft.physics.GravityField.HOME_ORBIT_RADIUS) {
					assertTrue(hot > 0.6, body.name() + " at " + distance + " should be hot: " + share);
				} else if (distance > 2 * dev.outercraft.physics.GravityField.HOME_ORBIT_RADIUS) {
					assertTrue(cold > 0.6, body.name() + " at " + distance + " should be cold: " + share);
				}
			}
		}
	}

	@Test
	void moonsAreBareRock() {
		Universe universe = Universe.forSeed(5);

		for (BodySpec body : universe.bodies()) {
			if (body.kind() == BodySpec.Kind.MOON) {
				assertEquals(Map.of(PlanetBiome.BARREN, 1.0), census(universe, body), body.name());
				assertEquals(PlanetBiome.BARREN, PlanetClimate.of(universe, body).biomeAt(0, -body.halfWidth() / 2.0, 3));
			}
		}
	}

	@Test
	void biomesRunOnOverEdges() {
		Universe universe = Universe.forSeed(20261117L);
		BodySpec cradle = universe.home();
		PlanetClimate climate = PlanetClimate.of(universe, cradle);
		int r = cradle.halfWidth(), same = 0, total = 0;

		// Along every edge, two points a fraction of a block apart, one on each face.
		for (int a = 0; a < 3; a++) {
			for (int b = 0; b < 3; b++) {
				if (a == b) {
					continue;
				}

				int c = 3 - a - b;

				for (int sa = -1; sa <= 1; sa += 2) {
					for (int sb = -1; sb <= 1; sb += 2) {
						for (double t = -r + 1.5; t < r - 1; t += 3) {
							double[] p = new double[3], q = new double[3];
							p[a] = sa * (r - 0.25);
							p[b] = sb * (r - 0.5);
							q[a] = sa * (r - 0.5);
							q[b] = sb * (r - 0.25);
							p[c] = q[c] = t;
							total++;
							same += climate.biomeAt(p[0], p[1], p[2]) == climate.biomeAt(q[0], q[1], q[2]) ? 1 : 0;
						}
					}
				}
			}
		}

		// The same one-block step taken in the middle of faces, where nothing special happens.
		int sameInside = 0, totalInside = 0;

		for (int a = 0; a < 3; a++) {
			for (int sa = -1; sa <= 1; sa += 2) {
				for (double u = -r / 2.0; u < r / 2.0; u += 3) {
					for (double v = -r / 2.0; v < r / 2.0; v += 9) {
						double[] p = new double[3], q = new double[3];
						p[a] = q[a] = sa * (r - 0.5);
						p[(a + 1) % 3] = u;
						q[(a + 1) % 3] = u + 1;
						p[(a + 2) % 3] = q[(a + 2) % 3] = v;
						totalInside++;
						sameInside += climate.biomeAt(p[0], p[1], p[2]) == climate.biomeAt(q[0], q[1], q[2]) ? 1 : 0;
					}
				}
			}
		}

		// Crossing an edge should change the biome no more often than any other small step does.
		double acrossEdges = 1 - same / (double) total, insideFaces = 1 - sameInside / (double) totalInside;
		System.out.printf("Biome changes per one-block step: across edges %.3f, inside faces %.3f%n", acrossEdges, insideFaces);
		assertTrue(acrossEdges <= 2 * insideFaces + 0.01, "biomes change across edges " + acrossEdges + " of the time, inside faces " + insideFaces);
	}

	@Test
	void deepDownThereAreCaveBiomes() {
		Universe universe = Universe.forSeed(20261117L);
		BodySpec cradle = universe.home();
		PlanetClimate climate = PlanetClimate.of(universe, cradle);
		int lush = 0, dripstone = 0, total = 0;

		for (int x = -100; x < 100; x += 7) {
			for (int z = -100; z < 100; z += 7) {
				for (int y = 40; y < 90; y += 10) {
					PlanetBiome biome = climate.biomeAt(x + 0.5, y + 0.5, z + 0.5);
					lush += biome == PlanetBiome.LUSH_CAVES ? 1 : 0;
					dripstone += biome == PlanetBiome.DRIPSTONE_CAVES ? 1 : 0;
					total++;
				}
			}
		}

		System.out.println("Underground: lush " + lush + ", dripstone " + dripstone + " of " + total);
		assertTrue(lush > total * 0.05 && dripstone > total * 0.05, "lush " + lush + ", dripstone " + dripstone + " of " + total);
		// Never at the surface.
		assertTrue(!climate.biomeAt(0.5, cradle.halfWidth() + 2.5, 0.5).isCave());
	}
}
