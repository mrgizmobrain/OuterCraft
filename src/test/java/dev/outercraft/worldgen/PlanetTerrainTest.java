package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Vector3i;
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

	/**
	 * Every cell near every edge, in the face's map that holds it (columns past the edge included),
	 * is ground, water or air exactly as the one definition of the ground says. Each cell is held by
	 * one face only, so neighboring faces then always agree. (A face's map keeps the ground as a
	 * heightfield, so where the ground hangs over air in a column, as it can near the corners of a
	 * planet as hilly as the "Tall" one here, the hanging sliver is left out: a few cells in millions.)
	 */
	@Test
	void everyFaceBuildsWhatTheGroundSaysRightOverItsEdges() {
		for (BodySpec body : new BodySpec[] {BODY, new BodySpec(0, "Other", R, 77L, 16), new BodySpec(0, "Tall", R, 5L, 32)}) {
			PlanetTerrain terrain = new PlanetTerrain(body);
			int checked = 0, wrong = 0, flaredGround = 0;
			String first = null;

			for (CubeFace face : CubeFace.values()) {
				FaceTransform t = new FaceTransform(face, 0, 0, 0);
				int far = R + terrain.maxRise() + 1;

				for (int x = -far; x < far; x++) {
					for (int z = -far; z < far; z++) {
						// Only near the edges: the middle of a face has no neighbor to disagree with.
						if (Math.max(Math.abs(x + 0.5), Math.abs(z + 0.5)) < R - 2 * terrain.maxDepth()) {
							continue;
						}

						int g = terrain.groundOffset(face, x, z);

						for (int y = R - terrain.maxDepth() - 3; y <= R + terrain.maxRise() + 2; y++) {
							if (!t.ownsPlotCell(x, y, z)) {
								continue;
							}

							Vector3i b = t.plotCellToBody(x, y, z, new Vector3i());
							Material m = terrain.materialAt(x, y, z, g);
							boolean ground = m != Material.AIR && m != Material.WATER;
							boolean expectGround = terrain.isGround(b.x, b.y, b.z), expectWater = terrain.isWater(b.x, b.y, b.z);
							checked++;

							if (ground != expectGround || (m == Material.WATER) != expectWater) {
								wrong++;

								if (first == null) {
									first = face + " column " + x + "," + z + " cell " + y + ": built " + m + ", but ground " + expectGround + " water " + expectWater;
								}
							}

							if (ground && Math.max(Math.abs(x + 0.5), Math.abs(z + 0.5)) > R) {
								flaredGround++;
							}
						}
					}
				}
			}

			System.out.println(body.name() + ": " + checked + " cells near edges, " + wrong + " built otherwise than the ground says, " + flaredGround
					+ " ground cells past the edges; first: " + first);
			assertTrue(body.terrainAmplitude() > R / 4 ? wrong <= checked / 100_000 : wrong == 0, body.name() + ": " + wrong + " cells wrong, the first " + first);
			assertTrue(flaredGround > 100, body.name() + ": hills should reach over the edges, found " + flaredGround + " ground cells past them");
		}
	}

	@Test
	void groundRunsOnOverEdgesInsteadOfFadingFlat() {
		int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;

		for (CubeFace face : CubeFace.values()) {
			for (int i = -R; i < R; i++) {
				for (int g : new int[] {TERRAIN.groundOffset(face, i, -R), TERRAIN.groundOffset(face, R - 1, i)}) {
					min = Math.min(min, g);
					max = Math.max(max, g);
				}
			}
		}

		assertTrue(max >= 6 && min <= -3, "edges should have hills and valleys, the ground there ranged " + min + " to " + max);
	}

	@Test
	void columnsFartherOutThanAnyHillHaveNoGround() {
		int far = R + TERRAIN.maxRise();
		assertEquals(PlanetTerrain.NO_GROUND, TERRAIN.groundOffset(CubeFace.POS_Y, far, 0));
		assertEquals(PlanetTerrain.NO_GROUND, TERRAIN.groundOffset(CubeFace.POS_Y, 0, -far - 1));
		assertEquals(Material.AIR, TERRAIN.materialAt(R + 3, R + 5, 0, PlanetTerrain.NO_GROUND));
	}

	/** Toward the cube's corners, which reach farthest from the center, even tall hills stay inside the build limit. */
	@Test
	void hillsStayUnderTheBuildLimitEvenAtTheCorners() {
		BodySpec tall = new BodySpec(0, "Tall", R, 5L, 32);
		PlanetTerrain terrain = new PlanetTerrain(tall);
		double highest = 0, limit = tall.buildRadius() - PlanetTerrain.BUILD_MARGIN + 1;
		int tallest = 0;

		for (int i = 0; i <= 2 * R; i++) {
			for (int j = 0; j <= 2 * R; j++) {
				for (int axis = 0; axis < 3; axis++) {
					for (int sign = -1; sign <= 1; sign += 2) {
						double[] s = new double[3];
						s[axis] = sign * R;
						s[(axis + 1) % 3] = i - R;
						s[(axis + 2) % 3] = j - R;
						int h = terrain.heightAt(s[0], s[1], s[2]);
						tallest = Math.max(tallest, h);
						highest = Math.max(highest, Math.sqrt(s[0] * s[0] + s[1] * s[1] + s[2] * s[2]) * (R + h) / R);
					}
				}
			}
		}

		assertTrue(tallest >= 20, "expected tall hills, the tallest was " + tallest);
		assertTrue(highest <= limit, "the ground reaches " + highest + " from the center, past " + limit);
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
		// Flat ground at the nominal surface stays dry.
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
