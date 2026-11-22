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

	/** A moon (hills, dark seas and craters) as hilly for its size as the hilliest the game makes. */
	private static BodySpec tallMoon() {
		return new BodySpec(1, "Moon", R, 5L, 8, BodySpec.Kind.MOON, new dev.outercraft.universe.Orbit(Integer.MAX_VALUE, 1e9, 0, 0, 0, 0, 0));
	}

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
	 * heightfield, so where the ground hangs over air or water in a column, as it can near the corners
	 * of a moon as hilly as the "Tall" one here, or where a steep sea floor or coast meets an edge, the
	 * hanging sliver is left out: a few cells in ten thousand, almost all under water.) The planets are
	 * low ones, with seas and mountains but few enough cells to check them all.
	 */
	@Test
	void everyFaceBuildsWhatTheGroundSaysRightOverItsEdges() {
		for (BodySpec body : new BodySpec[] {new BodySpec(0, "Low", R, 1234L, 6), new BodySpec(3, "Other", R, 77L, 6), tallMoon()}) {
			PlanetTerrain terrain = new PlanetTerrain(body);
			int checked = 0, wrong = 0, wrongInAir = 0, flaredGround = 0;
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
								// Above the sea, where a sliver left out would be in plain sight.
								wrongInAir += m == Material.WATER || expectWater ? 0 : 1;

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

			System.out.println(body.name() + ": " + checked + " cells near edges, " + wrong + " built otherwise than the ground says (" + wrongInAir + " above the sea), "
					+ flaredGround + " ground cells past the edges; first: " + first);
			assertTrue(wrong <= checked / 2_000, body.name() + ": " + wrong + " cells wrong, the first " + first);
			// A moon has no sea to hide them under, and crater walls near its edges are steep.
			assertTrue(wrongInAir <= checked / (body.kind() == BodySpec.Kind.MOON ? 20_000 : 100_000), body.name() + ": " + wrongInAir + " cells wrong above the sea");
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

	/**
	 * Within its bounds the ground has relief, and nowhere, mountains included, does a column stand
	 * more than a few blocks above all its neighbors: no towers a block wide. A moon's hills and
	 * craters slope gently in the middle half of each face: no step of more than 4 blocks (a crater's wall).
	 * (Mountains may have cliffs; and farther out a face's columns lean outward, so a slope rising
	 * toward the face's middle comes out steeper in them, the more so near the edges.)
	 */
	@Test
	void terrainHasReliefButNoSpikes() {
		BodySpec moon = new BodySpec(1, "Hills", R, 1234L, 8, BodySpec.Kind.MOON, new dev.outercraft.universe.Orbit(Integer.MAX_VALUE, 1e9, 0, 0, 0, 0, 0));

		for (PlanetTerrain terrain : new PlanetTerrain[] {TERRAIN, new PlanetTerrain(moon)}) {
			boolean hillsOnly = terrain.body().kind() == BodySpec.Kind.MOON;
			int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE, amplitude = terrain.body().terrainAmplitude();

			for (CubeFace face : CubeFace.values()) {
				int[][] g = new int[2 * R][2 * R];

				for (int x = -R; x < R; x++) {
					for (int z = -R; z < R; z++) {
						int h = g[x + R][z + R] = terrain.groundOffset(face, x, z);
						min = Math.min(min, h);
						max = Math.max(max, h);
						assertTrue(h <= terrain.maxRise() && h >= -terrain.maxDepth(), "height " + h + " out of bounds");
					}
				}

				for (int x = -R + 1; x < R - 1; x++) {
					for (int z = -R + 1; z < R - 1; z++) {
						int h = g[x + R][z + R], west = g[x + R - 1][z + R], east = g[x + R + 1][z + R], north = g[x + R][z + R - 1], south = g[x + R][z + R + 1];
						boolean held = R + h - 1 >= PlanetTerrain.lowestHeld(x, z) && R + east - 1 >= PlanetTerrain.lowestHeld(x + 1, z);
						boolean middle = Math.max(Math.abs(x + 1), Math.abs(z)) < R / 2;
						assertTrue(!hillsOnly || !held || !middle || Math.abs(h - east) <= 4, "cliff of " + Math.abs(h - east) + " on " + face + " at " + x + "," + z + " (heights " + h + ", " + east + ")");
						// Only where the column and its neighbors hold their own top cells (under a deep sea near an
						// edge a column's ground is a neighboring face's).
						boolean allHeld = R + h - 1 >= PlanetTerrain.lowestHeld(x, z) && R + west - 1 >= PlanetTerrain.lowestHeld(x - 1, z) && held
								&& R + north - 1 >= PlanetTerrain.lowestHeld(x, z - 1) && R + south - 1 >= PlanetTerrain.lowestHeld(x, z + 1);
						int tower = h - Math.max(Math.max(west, east), Math.max(north, south));
						assertTrue(!allHeld || tower <= 4, terrain.body().name() + ": a tower " + tower + " high on " + face + " at " + x + "," + z);
					}
				}
			}

			assertTrue(max >= (hillsOnly ? amplitude / 3 : amplitude), terrain.body().name() + ": expected hills, tallest was " + max);
			assertTrue(min <= (hillsOnly ? -2 : -amplitude), terrain.body().name() + ": expected valleys or seas, deepest was " + min);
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
		// Flat ground at the nominal surface stays dry.
		assertEquals(Material.TOP, TERRAIN.materialAt(0, R - 1, 0, 0));
		assertEquals(Material.AIR, TERRAIN.materialAt(0, R, 0, 0));
	}

	/** The ground depends on the seed (and, for the home planet's continents, on being home), not the name or other indices. */
	@Test
	void sameSeedSamePlanetDifferentSeedDifferentPlanet() {
		PlanetTerrain same = new PlanetTerrain(new BodySpec(0, "Other name", R, 1234L, 16));
		PlanetTerrain away = new PlanetTerrain(new BodySpec(7, "Away", R, 1234L, 16)), alsoAway = new PlanetTerrain(new BodySpec(9, "Also away", R, 1234L, 16));
		PlanetTerrain other = new PlanetTerrain(new BodySpec(0, "Test", R, 99L, 16));
		int differences = 0;

		for (int x = -R; x < R; x += 3) {
			for (int z = -R; z < R; z += 3) {
				int h = TERRAIN.groundOffset(CubeFace.POS_X, x, z);
				assertEquals(h, same.groundOffset(CubeFace.POS_X, x, z));
				assertEquals(away.groundOffset(CubeFace.POS_X, x, z), alsoAway.groundOffset(CubeFace.POS_X, x, z));

				if (h != other.groundOffset(CubeFace.POS_X, x, z)) {
					differences++;
				}
			}
		}

		assertNotEquals(0, differences);
	}
}
