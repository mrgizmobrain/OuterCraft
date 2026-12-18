package dev.outercraft.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;

/** Planets' cloud shells: where they sit, how cloudy, drifting, thicker in rain. */
class CloudShellTest {
	private static final Universe UNIVERSE = Universe.forSeed(42, 1.5);

	@Test
	void onlyPlanetsWithAirHaveClouds() {
		for (BodySpec body : UNIVERSE.bodies()) {
			CloudShell shell = CloudShell.of(body);
			PlanetType type = PlanetType.of(UNIVERSE, body);

			if (type != null && type.air().any()) {
				assertNotNull(shell, body.name());
				// The layer sits above the hills, and its top corners well inside the ceiling.
				assertTrue(shell.height() >= Math.min(CloudShell.LOWEST, 2 * body.terrainAmplitude()), body.name() + " clouds at " + shell.height());
				assertTrue(Math.sqrt(3) * shell.lowest() * (1 + CloudShell.THICK / shell.bottom()) < body.ceilingRadius() - 4, body.name() + "'s cloud corners should stay under the ceiling");
				assertEquals(2 * shell.bottom(), shell.cells() * shell.cellSize(), 1e-9, "whole cells fill a face");
				assertEquals(CloudShell.CELL, shell.cellSize(), 1, "cells about the game's own size");
			} else {
				assertNull(shell, body.name() + " has no air, so no clouds");
			}
		}

		CloudShell cradle = CloudShell.of(UNIVERSE.home());
		System.out.printf("Cradle's clouds: %.0f blocks up, %d cells along a face of the shell%n", cradle.height(), cradle.cells());
		assertEquals(78, cradle.height(), 3, "about 80 blocks up on Cradle");
		assertEquals(cradle.bottom(), cradle.lowest(), 1e-9, "flat all over at this size: the ceiling is far enough off");
	}

	/**
	 * A 10x world's planets have hills ten times as tall: the clouds are well above them over each face's
	 * middle, lower toward the cube's corners where the ceiling comes nearer, but still above the ground
	 * there, and the same for every face at a point they share.
	 */
	@Test
	void bigWorldsCloudsStandOverTheirHills() {
		BodySpec cradle = Universe.forSeed(42, 10).home();
		CloudShell shell = new CloudShell(cradle);
		int hills = cradle.terrainAmplitude();
		assertEquals(hills + CloudShell.OVER_HILLS, shell.height(), 1e-9, "over a face's middle");
		assertTrue(shell.lowest() > cradle.halfWidth() + 60, "the corners' clouds still over the ground: " + (shell.lowest() - cradle.halfWidth()));
		assertTrue(Math.sqrt(3) * shell.lowest() * (1 + CloudShell.THICK / shell.bottom()) < cradle.ceilingRadius() - 4, "the corners stay under the ceiling");

		// Lower only toward the corners: full height over most of each face, and along the middle of each edge.
		double r = shell.bottom();
		assertEquals(r, shell.bottomToward(0.5 * r, r, 0.5 * r), 1e-9);
		assertEquals(r, shell.bottomToward(r, r, 0), 1e-9);
		assertTrue(shell.bottomToward(0.95 * r, r, 0.95 * r) < r);

		// The same seen from any face (the layers meet at edges and corners).
		assertEquals(shell.bottomToward(0.9 * r, r, 0.7 * r), shell.bottomToward(r, 0.9 * r, -0.7 * r), 1e-9);
		assertEquals(shell.bottomToward(r, r, 0.8 * r), shell.bottomToward(-0.8 * r, -r, -r), 1e-9);
	}

	/** About half the sky is cloudy, more in rain, and the pattern drifts. */
	@Test
	void cloudsCoverHalfTheSkyMoreInRainAndDrift() {
		CloudShell cradle = CloudShell.of(UNIVERSE.home());
		double dry = cradle.coverage(0, 0, 1), wet = cradle.coverage(0, 1, 1);
		System.out.printf("Cradle's sky cloudy: %.2f dry, %.2f in rain%n", dry, wet);
		assertTrue(dry > 0.35 && dry < 0.6, "about half cloudy: " + dry);
		assertTrue(wet > dry + 0.2, "rain thickens the clouds: " + wet);

		// Over a minute the pattern moves on by about a cell (0.01 blocks a tick).
		int changed = 0, cells = 0;

		for (int i = 0; i < cradle.cells(); i++) {
			for (int j = 0; j < cradle.cells(); j++) {
				boolean before = cradle.cover(CubeFace.POS_Y, i, j, 0, 0) > 0.5f, after = cradle.cover(CubeFace.POS_Y, i, j, 1200, 0) > 0.5f;
				changed += before != after ? 1 : 0;
				cells++;
			}
		}

		System.out.printf("Cells of the top face that changed in a minute: %d of %d%n", changed, cells);
		assertTrue(changed > 0 && changed < cells / 4, "the clouds should drift, slowly: " + changed + " of " + cells);
		assertEquals(cradle.cover(CubeFace.NEG_X, 3, 7, 5000, 0.3f), CloudShell.of(UNIVERSE.home()).cover(CubeFace.NEG_X, 3, 7, 5000, 0.3f));
	}

	/** Deserts and frozen worlds have fewer clouds than Cradle, ocean worlds more; a hothouse is overcast; airless worlds have none. */
	@Test
	void howCloudyByType() {
		Map<PlanetType, List<Double>> coverage = new EnumMap<>(PlanetType.class);

		for (long seed = 0; seed < 24; seed++) {
			Universe universe = Universe.forSeed(seed);

			for (BodySpec body : universe.bodies()) {
				PlanetType type = PlanetType.of(universe, body);
				CloudShell shell = CloudShell.of(body);

				if (type == null || !type.air().any()) {
					assertNull(shell, body.name() + " (" + type + ") has no air, so no clouds");
				} else {
					coverage.computeIfAbsent(type, k -> new ArrayList<>()).add(shell.coverage(0, 0, 2));
				}
			}
		}

		Map<PlanetType, Double> mean = new EnumMap<>(PlanetType.class);
		coverage.forEach((type, values) -> mean.put(type, values.stream().mapToDouble(Double::doubleValue).average().orElseThrow()));
		System.out.println("Sky cloudy on average, by type: " + mean);
		double temperate = mean.get(PlanetType.TEMPERATE);
		assertTrue(mean.get(PlanetType.OCEAN) > temperate + 0.05, "ocean worlds should be cloudier: " + mean);
		assertTrue(mean.get(PlanetType.DESERT) < 0.2, "deserts should have few clouds: " + mean);
		assertTrue(mean.get(PlanetType.FROZEN) < temperate - 0.1, "frozen worlds should have fewer clouds: " + mean);
		assertTrue(coverage.get(PlanetType.HOTHOUSE).stream().allMatch(c -> c > 0.97), "hothouses should be overcast: " + coverage.get(PlanetType.HOTHOUSE));
	}

	@Test
	void eachKindOfWorldIsAsCloudyAsBefore() {
		assertEquals(0, CloudShell.clearer(dev.outercraft.universe.PlanetType.TEMPERATE), 1e-12);
		assertEquals(-0.06, CloudShell.clearer(dev.outercraft.universe.PlanetType.OCEAN), 1e-12);
		assertEquals(0.24, CloudShell.clearer(dev.outercraft.universe.PlanetType.DESERT), 1e-12);
		assertEquals(0.1, CloudShell.clearer(dev.outercraft.universe.PlanetType.FROZEN), 1e-12);
		assertEquals(-0.8, CloudShell.clearer(dev.outercraft.universe.PlanetType.HOTHOUSE), 1e-12);
		assertEquals(-0.25, CloudShell.clearer(dev.outercraft.universe.PlanetType.GAS_GIANT), 1e-12);
		assertEquals(0, CloudShell.clearer(dev.outercraft.universe.PlanetType.SCORCHED), 1e-12);
	}
}
