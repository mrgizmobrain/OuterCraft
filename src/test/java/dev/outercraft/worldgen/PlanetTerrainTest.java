package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.worldgen.PlanetTerrain.Material;

class PlanetTerrainTest {
	private static final int R = 64;
	private static final BodySpec BODY = new BodySpec(0, "Test", R, 1234L, 16);
	private static final PlanetTerrain TERRAIN = new PlanetTerrain(BODY);

	@Test
	void noiseIsDeterministicBoundedAndSeedDependent() {
		Noise3 a = new Noise3(42), b = new Noise3(42), c = new Noise3(43);
		boolean differs = false;

		for (int i = 0; i < 2000; i++) {
			double x = i * 0.37 - 300, y = i * 0.11 + 5, z = i * -0.23;
			double v = a.sample(x, y, z);
			assertEquals(v, b.sample(x, y, z));
			assertTrue(Math.abs(v) <= 1.05, "noise out of range: " + v);
			differs |= v != c.sample(x, y, z);
		}

		assertTrue(differs, "different seeds must give different noise");
	}

	@Test
	void everyFaceMeetsItsNeighboursAtExactlyGroundLevel() {
		for (CubeFace face : CubeFace.values()) {
			for (int i = -R; i < R; i++) {
				// The outermost ring of columns on every face is perfectly flat.
				assertEquals(0, TERRAIN.groundOffset(face, i, -R), face + " edge");
				assertEquals(0, TERRAIN.groundOffset(face, i, R - 1), face + " edge");
				assertEquals(0, TERRAIN.groundOffset(face, -R, i), face + " edge");
				assertEquals(0, TERRAIN.groundOffset(face, R - 1, i), face + " edge");
			}
		}
	}

	@Test
	void columnsBeyondTheFaceHaveNoGround() {
		assertEquals(PlanetTerrain.NO_GROUND, TERRAIN.groundOffset(CubeFace.POS_Y, R, 0));
		assertEquals(PlanetTerrain.NO_GROUND, TERRAIN.groundOffset(CubeFace.POS_Y, 0, -R - 1));
		assertEquals(Material.AIR, TERRAIN.materialAt(R + 3, R + 5, 0, PlanetTerrain.NO_GROUND));
	}

	@Test
	void terrainHasReliefButNoSpikes() {
		int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;

		for (CubeFace face : CubeFace.values()) {
			for (int x = -R; x < R; x++) {
				for (int z = -R; z < R; z++) {
					int h = TERRAIN.groundOffset(face, x, z);
					min = Math.min(min, h);
					max = Math.max(max, h);
					assertTrue(Math.abs(h) <= BODY.terrainAmplitude(), "height beyond amplitude");

					if (x + 1 < R) {
						int step = Math.abs(h - TERRAIN.groundOffset(face, x + 1, z));
						assertTrue(step <= 3, "cliff of " + step + " on " + face + " at " + x + "," + z);
					}
				}
			}
		}

		assertTrue(max >= 5, "expected some hills, tallest was " + max);
		assertTrue(min <= -2, "expected some valleys, deepest was " + min);
	}

	/**
	 * A valley must never dig below the 45-degree boundary: the floor of every column has to be one
	 * of that face's own blocks, otherwise the neighbouring face's sideways-oriented blocks would be
	 * exposed as the ground.
	 */
	@Test
	void valleyFloorsAreMadeOfTheFacesOwnBlocks() {
		for (CubeFace face : CubeFace.values()) {
			FaceTransform t = new FaceTransform(face, 0, 0, 0);

			for (int x = -R; x < R; x++) {
				for (int z = -R; z < R; z++) {
					int h = TERRAIN.groundOffset(face, x, z);

					if (h < 0) {
						int top = R + h - 1;
						assertTrue(t.ownsPlotCell(x, top, z), face + " valley floor at " + x + "," + z + " belongs to a neighbour");
					}
				}
			}
		}
	}

	@Test
	void groundIsLayeredAndTheCoreIsSolid() {
		int h = 5;
		int top = R + h - 1;
		assertEquals(Material.AIR, TERRAIN.materialAt(0, top + 1, 0, h));
		assertEquals(Material.TOP, TERRAIN.materialAt(0, top, 0, h));
		assertEquals(Material.FILLER, TERRAIN.materialAt(0, top - 1, 0, h));
		assertEquals(Material.FILLER, TERRAIN.materialAt(0, top - 3, 0, h));
		assertEquals(Material.ROCK, TERRAIN.materialAt(0, top - 4, 0, h));
		assertEquals(Material.ROCK, TERRAIN.materialAt(0, BODY.coreHalfWidth(), 0, h));
		assertEquals(Material.CORE, TERRAIN.materialAt(0, BODY.coreHalfWidth() - 1, 0, h));
		assertEquals(Material.CORE, TERRAIN.materialAt(0, 0, 0, h));
	}

	@Test
	void valleysBelowSeaLevelFillWithWaterOverSand() {
		int h = -4;
		int top = R + h - 1;
		int seaTop = R + PlanetTerrain.SEA_LEVEL_OFFSET - 1;
		assertEquals(Material.SHORE, TERRAIN.materialAt(0, top, 0, h));
		assertEquals(Material.WATER, TERRAIN.materialAt(0, top + 1, 0, h));
		assertEquals(Material.WATER, TERRAIN.materialAt(0, seaTop, 0, h));
		assertEquals(Material.AIR, TERRAIN.materialAt(0, seaTop + 1, 0, h));
		// Flat ground at the nominal surface stays dry, so water can never reach a cube edge.
		assertEquals(Material.TOP, TERRAIN.materialAt(0, R - 1, 0, 0));
		assertEquals(Material.AIR, TERRAIN.materialAt(0, R, 0, 0));
	}

	@Test
	void sameSeedSamePlanetDifferentSeedDifferentPlanet() {
		PlanetTerrain same = new PlanetTerrain(new BodySpec(7, "Other index", R, 1234L, 16));
		PlanetTerrain other = new PlanetTerrain(new BodySpec(0, "Test", R, 99L, 16));
		int differences = 0;

		for (int x = -R; x < R; x += 3) {
			for (int z = -R; z < R; z += 3) {
				int h = TERRAIN.groundOffset(CubeFace.POS_X, x, z);
				assertEquals(h, same.groundOffset(CubeFace.POS_X, x, z));

				if (h != other.groundOffset(CubeFace.POS_X, x, z)) {
					differences++;
				}
			}
		}

		assertNotEquals(0, differences);
	}
}
