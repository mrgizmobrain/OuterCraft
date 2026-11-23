package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Set;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/** Planets' continents, seas and mountain ranges, sampled over whole planets of several worlds. */
class LandformsTest {
	private static final long[] SEEDS = {0, 1, 42, 777, 20261121};
	private static final double SCALE = 1.5;

	/** What one planet's surface is made of, sampled every few blocks. */
	private record Survey(double ocean, double belowSea, int highest, int lowest, double rangesInlandLeast, Set<PlanetBiome> biomes) {}

	private static Survey survey(Universe universe, BodySpec body, int step) {
		PlanetTerrain terrain = new PlanetTerrain(body);
		PlanetClimate climate = new PlanetClimate(body, PlanetClimate.starDistance(universe, body));
		int r = body.halfWidth();
		long cells = 0, ocean = 0, belowSea = 0;
		int highest = Integer.MIN_VALUE, lowest = Integer.MAX_VALUE;
		double rangesInlandLeast = Double.POSITIVE_INFINITY;
		Set<PlanetBiome> biomes = EnumSet.noneOf(PlanetBiome.class);
		Vector3d s = new Vector3d();

		for (CubeFace face : CubeFace.values()) {
			for (int i = -r; i < r; i += step) {
				for (int j = -r; j < r; j += step) {
					face.localToBody().apply(s.set(i + 0.5, r, j + 0.5), s);
					int h = terrain.heightAt(s.x, s.y, s.z);
					double inland = terrain.inland(s.x, s.y, s.z);
					cells++;
					ocean += inland < 0 ? 1 : 0;
					belowSea += h < PlanetTerrain.SEA_LEVEL_OFFSET ? 1 : 0;
					highest = Math.max(highest, h);
					lowest = Math.min(lowest, h);

					if (h > 1.5 * body.terrainAmplitude()) {
						rangesInlandLeast = Math.min(rangesInlandLeast, inland);
					}

					biomes.add(climate.surfaceBiomeAt(s.x, s.y, s.z, h));
				}
			}
		}

		return new Survey(ocean / (double) cells, belowSea / (double) cells, highest, lowest, rangesInlandLeast, biomes);
	}

	@Test
	void everyPlanetHasItsTypesShareOfOcean() {
		for (long seed : SEEDS) {
			Universe universe = Universe.forSeed(seed, SCALE);

			for (BodySpec body : universe.bodies()) {
				// Gas giants have no ground, only a deck of cloud (GiantClouds).
				if (body.kind() != BodySpec.Kind.PLANET || dev.outercraft.universe.PlanetType.of(universe, body) == dev.outercraft.universe.PlanetType.GAS_GIANT) {
					continue;
				}

				Survey survey = survey(universe, body, Math.max(2, body.halfWidth() / 48));
				System.out.printf("seed %d %s (%s): ocean %.3f, below sea %.3f, heights %d to %d (hills %d)%n", seed, body.name(), dev.outercraft.universe.PlanetType.of(universe, body),
						survey.ocean(), survey.belowSea(), survey.lowest(),
						survey.highest(), body.terrainAmplitude());
				double share = new PlanetTerrain(body).oceanShare();
				assertEquals(share, survey.ocean(), 0.03, seed + " " + body.name() + ": ocean share");
				// Lakes inland and islands at sea move the waterline a little either way.
				assertEquals(share, survey.belowSea(), 0.08, seed + " " + body.name() + ": share below the sea's level");
			}
		}
	}

	/** Cradle's ranges reach two to three times its hills' height (lower away from the middles of faces), stay under their limit, and rise only well inland. */
	@Test
	void mountainsRiseWellInlandToAboutThreeHills() {
		for (long seed : SEEDS) {
			Universe universe = Universe.forSeed(seed, SCALE);
			BodySpec cradle = universe.body(0);
			PlanetTerrain terrain = new PlanetTerrain(cradle);
			Survey survey = survey(universe, cradle, 2);
			int hills = cradle.terrainAmplitude();
			System.out.printf("seed %d: Cradle's peaks %d (hills %d, limit %d), sea floor %d, ranges inland from %.2f%n", seed, survey.highest(), hills, terrain.maxRise(),
					survey.lowest(), survey.rangesInlandLeast());
			assertTrue(survey.highest() >= 2 * hills && survey.highest() <= terrain.maxRise(), seed + ": highest peak " + survey.highest());
			assertTrue(survey.lowest() <= -1.8 * hills && survey.lowest() >= -terrain.maxDepth(), seed + ": deepest sea " + survey.lowest());
			assertTrue(survey.rangesInlandLeast() > 0.25, seed + ": mountains should rise only well inland, one rose at " + survey.rangesInlandLeast());
		}
	}

	/** Every kind of mountain biome turns up somewhere among the worlds' planets. */
	@Test
	void mountainBiomesAppear() {
		Set<PlanetBiome> seen = EnumSet.noneOf(PlanetBiome.class);

		for (long seed : SEEDS) {
			Universe universe = Universe.forSeed(seed, SCALE);

			for (BodySpec body : universe.bodies()) {
				if (body.kind() == BodySpec.Kind.PLANET) {
					seen.addAll(survey(universe, body, Math.max(2, body.halfWidth() / 64)).biomes());
				}
			}
		}

		System.out.println("Biomes seen: " + seen);

		for (PlanetBiome peak : new PlanetBiome[] {PlanetBiome.FROZEN_PEAKS, PlanetBiome.JAGGED_PEAKS, PlanetBiome.STONY_PEAKS, PlanetBiome.GROVE, PlanetBiome.WINDSWEPT_HILLS,
				PlanetBiome.MEADOW, PlanetBiome.SNOWY_SLOPES}) {
			assertTrue(seen.contains(peak), peak + " should appear on some planet");
		}
	}

	/** Where players first appear, the middle of Cradle's top face, is dry land a little inland, with no mountain on top of it. */
	@Test
	void playersStartOnLand() {
		for (long seed = 0; seed < 24; seed++) {
			BodySpec cradle = Universe.forSeed(seed * 7919, SCALE).body(0);
			PlanetTerrain terrain = new PlanetTerrain(cradle);
			int r = cradle.halfWidth();
			int middle = terrain.heightAt(0, r, 0);
			double inland = terrain.inland(0, r, 0);
			assertTrue(middle >= 0 && middle < cradle.terrainAmplitude(), "seed " + seed * 7919 + ": the middle of the top face is at " + middle);
			assertTrue(inland >= 0.15, "seed " + seed * 7919 + ": the middle of the top face is only " + inland + " inland");
		}
	}
}
