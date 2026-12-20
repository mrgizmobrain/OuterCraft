package dev.outercraft.worldgen;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.environment.LocalWeather;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Desert and ocean worlds (6c.4 milestone 3): their climates by warmth and latitude, dunes, archipelagos and deep seas, ore. */
class DesertsAndOceansTest {
	private static final double SCALE = 1.5;

	/** The planets of a type in the worlds of the first seeds, with the universe each is in. */
	private static List<Object[]> all(PlanetType type, int seeds) {
		List<Object[]> found = new ArrayList<>();

		for (long seed = 1; seed <= seeds; seed++) {
			Universe universe = Universe.forSeed(seed, SCALE);

			for (BodySpec body : universe.bodies()) {
				if (body.kind() == BodySpec.Kind.PLANET && universe.type(body) == type) {
					found.add(new Object[] {universe, body});
				}
			}
		}

		return found;
	}

	/** The share of each surface biome, sampled over the whole surface; and, separately, near the poles and round the equator. */
	private record Census(Map<PlanetBiome, Double> all, Map<PlanetBiome, Double> poles, Map<PlanetBiome, Double> equator) {}

	private static Census census(Universe universe, BodySpec body) {
		PlanetClimate climate = new PlanetClimate(body, PlanetClimate.starDistance(universe, body));
		PlanetTerrain terrain = PlanetTerrain.of(body);
		Map<PlanetBiome, Double> all = new EnumMap<>(PlanetBiome.class), poles = new EnumMap<>(PlanetBiome.class), equator = new EnumMap<>(PlanetBiome.class);
		int r = body.halfWidth(), step = Math.max(2, r / 40), n = 0, nPoles = 0, nEquator = 0;
		Vector3d s = new Vector3d();

		for (CubeFace face : CubeFace.values()) {
			for (int i = -r; i < r; i += step) {
				for (int j = -r; j < r; j += step) {
					face.localToBody().apply(s.set(i + 0.5, r, j + 0.5), s);
					PlanetBiome biome = climate.surfaceBiomeAt(s.x, s.y, s.z, terrain.heightAt(s.x, s.y, s.z));
					double latitude = PlanetTerrain.latitude(s.x, s.y, s.z);
					all.merge(biome, 1.0, Double::sum);
					n++;

					if (latitude > 0.98) {
						poles.merge(biome, 1.0, Double::sum);
						nPoles++;
					} else if (latitude < 0.2) {
						equator.merge(biome, 1.0, Double::sum);
						nEquator++;
					}
				}
			}
		}

		int total = n, totalPoles = nPoles, totalEquator = nEquator;
		all.replaceAll((k, v) -> v / total);
		poles.replaceAll((k, v) -> v / totalPoles);
		equator.replaceAll((k, v) -> v / totalEquator);
		return new Census(all, poles, equator);
	}

	private static double share(Map<PlanetBiome, Double> census, PlanetBiome... biomes) {
		double sum = 0;

		for (PlanetBiome biome : biomes) {
			sum += census.getOrDefault(biome, 0.0);
		}

		return sum;
	}

	/** A desert's overall temperature follows its warmth: the usual ones, cooler than Cradle, are cold; the rare hot one hot. */
	@Test
	void desertsAreColdOrHotByTheirWarmth() {
		assertTrue(PlanetClimate.desertTemperature(0.69) < -0.5, "a desert at 0.69 of Cradle's warmth should be cold");
		assertTrue(PlanetClimate.desertTemperature(0.78) < 0, "a desert at 0.78 should be cold");
		assertTrue(PlanetClimate.desertTemperature(1.29) > 0.9, "a desert at 1.29 should be hot");
	}

	/**
	 * Cold deserts are mostly rusty cold desert, with a little warm sand and badlands; every desert has
	 * caps of ice at its poles and none round its equator, and nothing green but savanna.
	 */
	@Test
	void desertsAreRustyWithIceCaps() {
		int cold = 0;

		for (Object[] found : all(PlanetType.DESERT, 12)) {
			Universe universe = (Universe) found[0];
			BodySpec body = (BodySpec) found[1];
			Census census = census(universe, body);
			double base = PlanetClimate.of(universe, body).baseTemperature();
			System.out.printf("%s (warmth %.2f, temperature %.2f): %s%n  poles %s%n  equator %s%n", body.name(), PlanetType.warmth(body), base, census.all(), census.poles(),
					census.equator());
			double ice = share(census.poles(), PlanetBiome.ICE_SPIKES, PlanetBiome.FROZEN_OCEAN, PlanetBiome.SNOWY_SLOPES);
			assertTrue(ice > 0.8, body.name() + ": its poles should be ice: " + census.poles());
			assertEquals(0, share(census.equator(), PlanetBiome.ICE_SPIKES), 1e-9, body.name() + ": no ice caps round its equator");
			double caps = share(census.all(), PlanetBiome.ICE_SPIKES);
			assertTrue(caps > 0.01 && caps < 0.12, body.name() + ": the caps should be a small share of it: " + caps);
			assertEquals(0, share(census.all(), PlanetBiome.JUNGLE, PlanetBiome.SPARSE_JUNGLE, PlanetBiome.SWAMP, PlanetBiome.FOREST, PlanetBiome.PLAINS, PlanetBiome.MEADOW), 1e-9,
					body.name() + ": nothing green but savanna");

			if (base < 0) {
				cold++;
				assertTrue(share(census.all(), PlanetBiome.COLD_DESERT) > 0.45, body.name() + ": a cold desert should be mostly rusty: " + census.all());
			}
		}

		assertTrue(cold > 3, "most deserts should be cold ones: " + cold);
	}

	/** Ocean worlds' poles are frozen sea, their equators warm sea; deep oceans cover much of them. Cradle's climate has no poles. */
	@Test
	void oceanWorldsHaveFrozenPolesAndWarmDeepSeas() {
		for (Object[] found : all(PlanetType.OCEAN, 12)) {
			Universe universe = (Universe) found[0];
			BodySpec body = (BodySpec) found[1];
			Census census = census(universe, body);
			System.out.printf("%s: %s%n  poles %s%n  equator %s%n", body.name(), census.all(), census.poles(), census.equator());
			double frozen = share(census.poles(), PlanetBiome.FROZEN_OCEAN, PlanetBiome.DEEP_FROZEN_OCEAN, PlanetBiome.ICE_SPIKES, PlanetBiome.SNOWY_PLAINS,
					PlanetBiome.SNOWY_TAIGA, PlanetBiome.SNOWY_SLOPES, PlanetBiome.FROZEN_PEAKS, PlanetBiome.GROVE, PlanetBiome.JAGGED_PEAKS);
			assertTrue(frozen > 0.8, body.name() + ": its poles should be frozen: " + census.poles());
			double warm = share(census.equator(), PlanetBiome.LUKEWARM_OCEAN, PlanetBiome.WARM_OCEAN, PlanetBiome.DEEP_LUKEWARM_OCEAN);
			assertTrue(warm > 0.15, body.name() + ": round its equator there should be warm sea: " + census.equator());
			assertTrue(share(census.equator(), PlanetBiome.FROZEN_OCEAN, PlanetBiome.DEEP_FROZEN_OCEAN) < 0.05, body.name() + ": hardly any frozen sea round its equator");
			double frozenSea = share(census.all(), PlanetBiome.FROZEN_OCEAN, PlanetBiome.DEEP_FROZEN_OCEAN);
			System.out.printf("  frozen sea %.3f of it%n", frozenSea);
			assertTrue(frozenSea > 0.02 && frozenSea < 0.15, body.name() + ": its frozen seas should be polar, not a big share of it: " + frozenSea);
			double deep = share(census.all(), PlanetBiome.DEEP_OCEAN, PlanetBiome.DEEP_COLD_OCEAN, PlanetBiome.DEEP_FROZEN_OCEAN, PlanetBiome.DEEP_LUKEWARM_OCEAN);
			assertTrue(deep > 0.35, body.name() + ": most of its sea should be deep: " + deep);
		}

		Universe universe = Universe.forSeed(1, SCALE);
		assertEquals(0, PlanetClimate.of(universe, universe.home()).latitudeShift(1, 1, 1), 1e-9, "Cradle's climate has no poles");
	}

	/** An ocean world's land is many islands: far more separate pieces of land than Cradle's, over seas far deeper. */
	@Test
	void oceanWorldsAreArchipelagosOverDeepSeas() {
		Universe home = Universe.forSeed(1, SCALE);
		int cradleIslands = islands(home.home());

		for (Object[] found : all(PlanetType.OCEAN, 8)) {
			BodySpec body = (BodySpec) found[1];
			PlanetTerrain terrain = PlanetTerrain.of(body);
			int islands = islands(body);
			System.out.printf("%s: %d islands (Cradle %d), deepest %d (hills %d)%n", body.name(), islands, cradleIslands, -terrain.maxDepth(), body.terrainAmplitude());
			assertTrue(islands > 3 * Math.max(1, cradleIslands), body.name() + " should be an archipelago: " + islands + " islands against Cradle's " + cradleIslands);
			assertTrue(terrain.maxDepth() > 3 * body.terrainAmplitude(), body.name() + "'s seas should be deep: " + terrain.maxDepth());
		}
	}

	/** Separate pieces of land on a body's faces (each face on its own), from a grid every few blocks. */
	private static int islands(BodySpec body) {
		PlanetTerrain terrain = PlanetTerrain.of(body);
		int r = body.halfWidth(), step = Math.max(2, r / 64), n = 2 * r / step, count = 0;

		for (CubeFace face : CubeFace.values()) {
			boolean[] land = new boolean[n * n], seen = new boolean[n * n];

			for (int i = 0; i < n; i++) {
				for (int j = 0; j < n; j++) {
					land[i * n + j] = terrain.groundOffset(face, -r + i * step, -r + j * step) >= PlanetTerrain.SEA_LEVEL_OFFSET;
				}
			}

			for (int start = 0; start < n * n; start++) {
				if (!land[start] || seen[start]) {
					continue;
				}

				count++;
				ArrayDeque<Integer> queue = new ArrayDeque<>(List.of(start));
				seen[start] = true;

				while (!queue.isEmpty()) {
					int k = queue.poll(), i = k / n, j = k % n;
					int[][] next = {{i + 1, j}, {i - 1, j}, {i, j + 1}, {i, j - 1}};

					for (int[] c : next) {
						if (c[0] >= 0 && c[0] < n && c[1] >= 0 && c[1] < n && land[c[0] * n + c[1]] && !seen[c[0] * n + c[1]]) {
							seen[c[0] * n + c[1]] = true;
							queue.add(c[0] * n + c[1]);
						}
					}
				}
			}
		}

		return count;
	}

	/** Deserts' plains have fields of dunes several blocks high, none near the poles; no other world has any. */
	@Test
	void desertsHaveDunes() {
		Object[] found = all(PlanetType.DESERT, 4).getFirst();
		BodySpec body = (BodySpec) found[1];
		PlanetTerrain terrain = PlanetTerrain.of(body);
		int r = body.halfWidth(), cells = 0, duned = 0;
		double highest = 0;
		Vector3d s = new Vector3d();

		for (CubeFace face : CubeFace.values()) {
			for (int i = -r; i < r; i += 2) {
				for (int j = -r; j < r; j += 2) {
					face.localToBody().apply(s.set(i + 0.5, r, j + 0.5), s);
					double dune = terrain.duneAt(s.x, s.y, s.z);
					cells++;
					duned += dune > 1 ? 1 : 0;
					highest = Math.max(highest, dune);

					if (PlanetTerrain.latitude(s.x, s.y, s.z) > 0.92) {
						assertEquals(0, dune, 1e-9, "no dunes on the polar caps");
					}
				}
			}
		}

		System.out.printf("%s: dunes over %.3f of it, the highest %.1f blocks%n", body.name(), duned / (double) cells, highest);
		assertTrue(duned / (double) cells > 0.05 && duned / (double) cells < 0.5, "dunes: " + duned / (double) cells);
		assertTrue(highest > 4 && highest < 12, "the highest dune: " + highest);

		BodySpec cradle = Universe.forSeed(1, SCALE).home();
		assertEquals(0, PlanetTerrain.of(cradle).duneAt(0, cradle.halfWidth(), 0), 1e-9, "Cradle has no dunes");
	}

	/** Deserts have twice the gold and half again the iron; other living worlds the usual. */
	@Test
	void desertsAreRichInGoldAndIron() {
		assertEquals(2 * PlanetUnderground.Ore.GOLD.chance, PlanetUnderground.chance(PlanetUnderground.Ore.GOLD, PlanetType.DESERT), 1e-12);
		assertEquals(1.5 * PlanetUnderground.Ore.IRON.chance, PlanetUnderground.chance(PlanetUnderground.Ore.IRON, PlanetType.DESERT), 1e-12);
		assertEquals(PlanetUnderground.Ore.GOLD.chance, PlanetUnderground.chance(PlanetUnderground.Ore.GOLD, PlanetType.OCEAN), 1e-12);
		assertEquals(0, PlanetUnderground.chance(PlanetUnderground.Ore.ANCIENT_DEBRIS, PlanetType.DESERT), 1e-12);
	}

	/**
	 * An ocean world's caves are water all the way down to where lava would be, up to the sea's level,
	 * and open into its sea floor; a desert's are air with lava at the bottom, and its sea beds stay sealed.
	 */
	@Test
	void oceanWorldsCavesAreFlooded() {
		BodySpec ocean = (BodySpec) all(PlanetType.OCEAN, 10).getFirst()[1];
		PlanetUnderground wet = new PlanetUnderground(ocean);
		int sea = ocean.halfWidth() + PlanetTerrain.SEA_LEVEL_OFFSET;
		assertTrue(wet.flooded());
		assertEquals(PlanetUnderground.Fill.WATER, wet.fill(sea - 1));
		assertEquals(PlanetUnderground.Fill.WATER, wet.fill(ocean.coreHalfWidth() + 4));
		assertEquals(PlanetUnderground.Fill.AIR, wet.fill(sea));

		BodySpec desert = (BodySpec) all(PlanetType.DESERT, 10).getFirst()[1];
		PlanetUnderground dry = new PlanetUnderground(desert);
		assertFalse(dry.flooded());
		assertEquals(PlanetUnderground.Fill.AIR, dry.fill(desert.halfWidth() - 20));
		// Since 6d the deepest caves run on into the hollow core, air rather than lava.
		assertEquals(PlanetUnderground.Fill.AIR, dry.fill(desert.coreHalfWidth() + 4));

		assertTrue(openingsInTheSeaFloor(wet, ocean) > 0, ocean.name() + "'s caves should open into its sea floor");
		assertEquals(0, openingsInTheSeaFloor(dry, desert), desert.name() + "'s sea beds should stay sealed");
	}

	/** Cave cells in the top few blocks of a stretch of sea floor on a body's top face. */
	private static int openingsInTheSeaFloor(PlanetUnderground under, BodySpec body) {
		int r = body.halfWidth(), open = 0;

		for (int x = -60; x <= 60; x++) {
			for (int z = -60; z <= 60; z++) {
				for (int depth = 0; depth < 8; depth++) {
					int ly = r - 10 - depth;
					open += under.isCave(x, ly, z, depth, ly, true) ? 1 : 0;
				}
			}
		}

		return open;
	}

	/** Desert worlds have weather (their dust storms), but no rain or snow falls on them, even at sea; every other planet's does. */
	@Test
	void noRainOrSnowOnDeserts() {
		Universe universe = Universe.forSeed(1, SCALE);
		Universe.setCurrent(universe);

		try {
			int deserts = 0;

			for (BodySpec body : universe.bodies()) {
				if (body.kind() != BodySpec.Kind.PLANET) {
					continue;
				}

				FaceTransform top = body.faceTransform(CubeFace.POS_Y);
				double x = top.originX() + 0.5, z = top.originZ() + 0.5;
				boolean desert = universe.type(body) == PlanetType.DESERT;
				deserts += desert ? 1 : 0;
				assertTrue(LocalWeather.hasWeather(x, z), body.name() + " should have weather");
				assertEquals(!desert, LocalWeather.precipitates(x, z), body.name() + (desert ? " should have no rain or snow" : " should have rain and snow"));
			}

			assertTrue(deserts > 0, "the first world should have a desert");
		} finally {
			Universe.setCurrent(null);
		}
	}
}
