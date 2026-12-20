package dev.outercraft.worldgen;

import java.util.EnumMap;
import java.util.Map;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.Universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

	/** The share of a census taken by some biomes. */
	private static double shareOf(Map<PlanetBiome, Double> census, PlanetBiome... biomes) {
		double sum = 0;

		for (PlanetBiome biome : biomes) {
			sum += census.getOrDefault(biome, 0.0);
		}

		return sum;
	}

	/** Deserts are hot and dry, ocean worlds mostly sea; the lifeless types (frozen worlds among them) and moons have their own lifeless ground. */
	@Test
	void biomesFollowTheType() {
		Map<PlanetType, Integer> checked = new EnumMap<>(PlanetType.class);

		for (long seed = 0; seed < 16; seed++) {
			Universe universe = Universe.forSeed(seed);

			for (BodySpec body : universe.bodies()) {
				if (body.isStar() || body.index() == SystemGenerator.HOME) {
					continue;
				}

				PlanetType type = PlanetType.of(universe, body);
				Map<PlanetBiome, Double> share = census(universe, body);
				String about = "seed " + seed + " " + body.name() + " (" + type + "): " + share;
				checked.merge(type, 1, Integer::sum);

				if (type.lifeless()) {
					// Each lifeless type has its own lifeless ground, all over.
					PlanetBiome waste = switch (type) {
						case HOTHOUSE -> PlanetBiome.RED_WASTE;
						case FROZEN -> PlanetBiome.FROZEN_WASTE;
						case GAS_GIANT -> PlanetBiome.CLOUD_DECK;
						default -> PlanetBiome.BARREN;
					};
					assertTrue(waste.lifeless(), about);
					assertEquals(Map.of(waste, 1.0), share, about);
					// Deep down, near the core (below any of a frozen world's caverns; a hothouse's may be its sulfur caves).
					PlanetBiome deep = PlanetClimate.of(universe, body).biomeAt(0, -(body.coreHalfWidth() + 2.5), 3);
					assertTrue(deep == waste || type == PlanetType.HOTHOUSE && deep == PlanetBiome.SULFUR_CAVES, about + ": deep down " + deep);
					continue;
				}

				switch (type) {
					case DESERT -> {
						double dry = shareOf(share, PlanetBiome.DESERT, PlanetBiome.BADLANDS, PlanetBiome.SAVANNA, PlanetBiome.STONY_PEAKS, PlanetBiome.WARM_OCEAN, PlanetBiome.LUKEWARM_OCEAN,
								PlanetBiome.COLD_DESERT, PlanetBiome.ICE_SPIKES, PlanetBiome.SNOWY_SLOPES, PlanetBiome.COLD_OCEAN, PlanetBiome.FROZEN_OCEAN);
						assertTrue(dry > 0.75, "a desert world should be dry and hot: " + about);
						assertEquals(0, shareOf(share, PlanetBiome.JUNGLE, PlanetBiome.SPARSE_JUNGLE, PlanetBiome.SWAMP), "no jungles or swamps on a desert world: " + about);
					}
					case OCEAN -> {
						double sea = shareOf(share, PlanetBiome.FROZEN_OCEAN, PlanetBiome.COLD_OCEAN, PlanetBiome.OCEAN, PlanetBiome.LUKEWARM_OCEAN, PlanetBiome.WARM_OCEAN,
								PlanetBiome.DEEP_FROZEN_OCEAN, PlanetBiome.DEEP_COLD_OCEAN, PlanetBiome.DEEP_OCEAN, PlanetBiome.DEEP_LUKEWARM_OCEAN);
						assertTrue(sea > 0.7, "an ocean world should be mostly sea: " + about);
					}
					default -> {
						double ice = shareOf(share, PlanetBiome.ICE_SPIKES, PlanetBiome.FROZEN_OCEAN, PlanetBiome.FROZEN_PEAKS);
						assertTrue(ice < 0.2, "a temperate world should not be mostly ice: " + about);
					}
				}
			}
		}

		System.out.println("Planets and moons checked by type: " + checked);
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

	/**
	 * For biome mods: the game's climate values on a living world's land, none at sea or on a moon;
	 * weirdness kept off the river valleys; both halves of the region noise met.
	 */
	@Test
	void landClimateForBiomeMods() {
		Universe universe = Universe.forSeed(20261117L);
		BodySpec cradle = universe.home();
		PlanetClimate climate = PlanetClimate.of(universe, cradle);
		PlanetTerrain terrain = PlanetTerrain.of(cradle);
		int r = cradle.halfWidth(), step = Math.max(1, r / 40), land = 0, sea = 0, low = 0, high = 0;

		for (int x = -r + 1; x < r; x += step) {
			for (int z = -r + 1; z < r; z += step) {
				int ground = terrain.groundOffset(CubeFace.POS_Y, x, z);

				if (ground == PlanetTerrain.NO_GROUND) {
					continue;
				}

				// Just above the ground, in the body's axes (the face's own are turned).
				Vector3d s = terrain.surfacePoint(CubeFace.POS_Y, x, z, ground, new Vector3d()).mul((r + ground + 0.5) / r);
				PlanetClimate.LandClimate c = climate.landClimate(s.x, s.y, s.z);

				if (climate.biomeAt(s.x, s.y, s.z).name().contains("OCEAN")) {
					assertNull(c, "a sea at " + x + ", " + z);
					sea++;
				} else if (c != null) {
					assertTrue(Math.abs(c.target().weirdness()) >= PlanetClimate.VALLEYS * 10000 - 1, "weirdness " + c.target().weirdness());
					assertTrue(Math.abs(c.target().temperature()) <= 10000 && Math.abs(c.target().humidity()) <= 10000);
					land++;

					if (c.region() < 0.5) {
						low++;
					} else {
						high++;
					}
				}
			}
		}

		assertTrue(land > 100 && sea > 0, "land " + land + ", sea " + sea);
		assertTrue(low > 0 && high > 0, "regions " + low + " and " + high);
		BodySpec moon = universe.bodies().stream().filter(b -> b.kind() == BodySpec.Kind.MOON).findFirst().orElseThrow();
		assertNull(PlanetClimate.of(universe, moon).landClimate(0.5, moon.halfWidth() + 1.5, 0.5));
	}
}
