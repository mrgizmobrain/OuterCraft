package dev.outercraft.worldgen;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Ocean worlds' own ocean monuments (see {@link BuriedMonuments#oceanSite}). */
class OceanMonumentsTest {
	/**
	 * Every ocean world in these worlds has some, at most one a face; each lies inside its face's wedge down to its
	 * foundations, at the game's height, over sea floor no higher than a little over its base.
	 */
	@Test
	void oceanWorldsHaveMonumentsOverDeepSea() {
		int worlds = 0;

		for (long seed = 1; seed <= 12; seed++) {
			Universe universe = Universe.forSeed(seed, 1.5);

			for (BodySpec body : universe.bodies()) {
				if (universe.type(body) != PlanetType.OCEAN) {
					continue;
				}

				worlds++;
				PlanetTerrain terrain = PlanetTerrain.of(body);
				int r = body.halfWidth(), cells = (r + BuriedMonuments.OCEAN_CELL - 1) / BuriedMonuments.OCEAN_CELL, sites = 0;
				int[] perFace = new int[6];

				for (CubeFace face : CubeFace.values()) {
					for (int cx = -cells; cx < cells; cx++) {
						for (int cz = -cells; cz < cells; cz++) {
							BuriedMonuments.Site site = BuriedMonuments.oceanSite(body, face, cx, cz);

							if (site == null) {
								continue;
							}

							sites++;
							perFace[face.ordinal()]++;
							assertTrue(site.baseCell() == r - (PlotLayout.SURFACE_Y - BuriedMonuments.GAME_BASE), "at the game's height: " + site);
							assertTrue(Math.max(Math.abs(site.x()), Math.abs(site.z())) + BuriedMonuments.HALF + 1 < site.baseCell(), "inside the face's wedge: " + site);
							assertTrue(terrain.groundOffset(face, site.x(), site.z()) <= BuriedMonuments.GAME_BASE - PlotLayout.SURFACE_Y + BuriedMonuments.OCEAN_FLOOR_OVER_BASE,
									"over deep sea: " + site);
						}
					}
				}

				assertTrue(sites > 0, body.name() + " (seed " + seed + ", " + r + " across half) should have ocean monuments");
				assertTrue(Arrays.stream(perFace).allMatch(n -> n <= 1), body.name() + " should have at most one monument a face: " + Arrays.toString(perFace));
			}
		}

		assertTrue(worlds > 0, "some of these worlds should have an ocean world");
	}
}
