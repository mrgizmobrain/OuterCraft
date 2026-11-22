package dev.outercraft.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/** Planets' cloud shells: where they sit, how cloudy, drifting, thicker in rain. */
class CloudShellTest {
	private static final Universe UNIVERSE = Universe.forSeed(42, 1.5);

	@Test
	void onlyPlanetsWithAirHaveClouds() {
		for (BodySpec body : UNIVERSE.bodies()) {
			CloudShell shell = CloudShell.of(body);

			if (body.kind() == BodySpec.Kind.PLANET) {
				assertNotNull(shell, body.name());
				// The layer sits above the hills, and its top corners well inside the ceiling.
				assertTrue(shell.height() >= Math.min(CloudShell.LOWEST, 2 * body.terrainAmplitude()), body.name() + " clouds at " + shell.height());
				assertTrue(Math.sqrt(3) * (shell.bottom() + CloudShell.THICK) < body.ceilingRadius() - 4, body.name() + "'s cloud corners should stay under the ceiling");
				assertEquals(2 * shell.bottom(), shell.cells() * shell.cellSize(), 1e-9, "whole cells fill a face");
				assertEquals(CloudShell.CELL, shell.cellSize(), 1, "cells about the game's own size");
			} else {
				assertNull(shell, body.name() + " has no air, so no clouds");
			}
		}

		CloudShell cradle = CloudShell.of(UNIVERSE.home());
		System.out.printf("Cradle's clouds: %.0f blocks up, %d cells along a face of the shell%n", cradle.height(), cradle.cells());
		assertEquals(78, cradle.height(), 3, "about 80 blocks up on Cradle");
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
}
