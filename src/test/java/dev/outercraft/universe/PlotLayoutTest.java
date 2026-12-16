package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

class PlotLayoutTest {
	private static final int WORLD_LIMIT = 29_999_984;

	/** Runs a check with the layout of every world size the slider offers, and the narrowest and widest orbits at a few. */
	private static void atEverySize(Consumer<PlotLayout.Geometry> check) {
		for (double scale : WorldScale.STEPS) {
			check.accept(PlotLayout.Geometry.of(scale));
		}

		for (double scale : new double[] {1, 5, 10}) {
			check.accept(PlotLayout.Geometry.of(scale, 0.5));
			check.accept(PlotLayout.Geometry.of(scale, 1.5));
		}
	}

	/** Some systems' numbers to check: the first, some in each corner, and the last there is room for. */
	private static int[] systems(PlotLayout.Geometry g) {
		int last = g.cornerSystems() - 1;
		return new int[] {0, 1, 2, 3, 4, 5, 17, 1000, last / 2, last - 3, last - 1, last};
	}

	/** How far from a body's center its face maps can ever be used: the ceiling of the biggest body a world of this size can have. */
	private static int reach(double scale) {
		return (int) Math.ceil(BodySpec.ceilingRadius(WorldScale.halfWidth(WorldScale.LARGEST_BASE_HALF_WIDTH, scale)));
	}

	@Test
	void everySystemHasATileInTheCornersOutsideTheGalaxy() {
		atEverySize(g -> {
			double clear = Interstellar.REACH + PlotLayout.CORNER_MARGIN;

			for (int system : systems(g)) {
				int x = g.originX(system * BodySpec.PER_SYSTEM, CubeFace.POS_Y) - g.plotSize() / 2, z = g.originZ(system * BodySpec.PER_SYSTEM) - g.plotSize() / 2;
				assertEquals(0, Math.floorMod(x, g.tile()), "a tile's first plot is at its corner at " + g);
				assertEquals(0, Math.floorMod(z, g.tile()));
				int[][] corners = {{x, z}, {x + g.tile() - 1, z}, {x, z + g.tile() - 1}, {x + g.tile() - 1, z + g.tile() - 1}};

				for (int[] c : corners) {
					assertEquals(system, g.systemAt(c[0], c[1]), "system " + system + " at " + g);
					assertTrue((double) c[0] * c[0] + (double) c[1] * c[1] >= clear * clear, "outside the galaxy's circle at " + g);
					assertTrue(Math.abs(c[0]) < WORLD_LIMIT && Math.abs(c[1]) < WORLD_LIMIT, "inside the world at " + g);
					assertTrue(!Interstellar.over(c[0], c[1]));
				}
			}

			// Room for every system the galaxy can have.
			assertTrue(g.cornerSystems() >= Math.min(dev.outercraft.galaxy.Galaxy.TARGET, 40_000), "the corners hold " + g.cornerSystems() + " at " + g);
			// Nothing in the middle, between the stars.
			assertEquals(-1, g.systemAt(0, 0));
			assertEquals(-1, g.bodyIndexAt(1000, -1000));
			assertEquals(-1, g.orbitingIndexAt(-5, 5));
			assertEquals(-1, g.systemAt(20_000_000, 0));
		});
	}

	@Test
	void homesTileIsNearestTheMiddleInTheFirstCornerAndTheCornersTakeTurns() {
		PlotLayout.Geometry g = PlotLayout.Geometry.of(1);
		int x = g.originX(0, CubeFace.POS_Y), z = g.originZ(0);
		assertTrue(x > 0 && z > 0);
		assertTrue(Math.abs(x - z) <= g.tile(), "halfway between the axes: " + x + ", " + z);
		assertTrue(Math.hypot(x, z) < Interstellar.REACH + 2 * g.tile());
		assertTrue(g.originX(BodySpec.PER_SYSTEM, CubeFace.POS_Y) < 0 && g.originZ(BodySpec.PER_SYSTEM) > 0);
		assertTrue(g.originX(2 * BodySpec.PER_SYSTEM, CubeFace.POS_Y) < 0 && g.originZ(2 * BodySpec.PER_SYSTEM) < 0);
		assertTrue(g.originX(3 * BodySpec.PER_SYSTEM, CubeFace.POS_Y) > 0 && g.originZ(3 * BodySpec.PER_SYSTEM) < 0);
		assertEquals(4096, g.plotSize());
		assertEquals(-448, g.minY());
		assertEquals(384, g.maxY());
		assertEquals(120000, g.spaceRadius());
		System.out.printf("1x: home's planet at %d, %d; corners hold %,d; %.1f blocks a parsec%n", x, z, g.cornerSystems(), g.blocksPerParsec());
	}

	@Test
	void orbitingPlotsShareTheirSystemsTile() {
		atEverySize(g -> {
			int reach = OrbitingPlot.reachFor(g.scale());
			assertTrue(g.orbitingCenterY() - reach >= g.minY() && g.orbitingCenterY() + reach < g.maxY(), "a cluster fits the world's height at " + g);
			assertTrue(g.plotSize() >= 2 * reach + 1024, "clusters are a render distance apart at " + g);

			for (int system : systems(g)) {
				for (int k : new int[] {0, 1, 3, 4, 17, 63}) {
					int index = system * OrbitingPlot.PER_SYSTEM + k;
					int x = g.orbitingOriginX(index), z = g.orbitingOriginZ(index);
					assertEquals(index, g.orbitingIndexAt(x, z));
					assertEquals(system, g.systemAt(x, z));

					// Nothing else claims any of it.
					for (int[] corner : new int[][] {{x - reach, z - reach}, {x + reach, z + reach}, {x - reach, z + reach}, {x + reach, z - reach}}) {
						assertEquals(index, g.orbitingIndexAt(corner[0], corner[1]), "corner of plot " + index);
						assertEquals(-1, g.bodyIndexAt(corner[0], corner[1]));
						assertEquals(-1, g.spaceBodyIndexAt(corner[0], g.orbitingCenterY(), corner[1]));
						assertTrue(!Interstellar.isIn(corner[0], g.orbitingCenterY(), corner[1]));
					}
				}
			}
		});
	}

	@Test
	void everyPlotCenterMapsBackToItsBodyAndFace() {
		atEverySize(g -> {
			for (int system : systems(g)) {
				for (int index : new int[] {0, 1, 2, 3, 30, 31}) {
					int body = system * BodySpec.PER_SYSTEM + index;

					for (CubeFace face : CubeFace.values()) {
						int x = g.originX(body, face), z = g.originZ(body);
						assertEquals(body, g.bodyIndexAt(x, z));
						assertEquals(face, g.faceAt(x));

						// Also true at the far corners of the area a face can ever use.
						int reach = reach(g.scale());
						assertEquals(body, g.bodyIndexAt(x - reach, z + reach), "at " + g);
						assertEquals(face, g.faceAt(x + reach), "at " + g);
					}
				}
			}
		});
	}

	@Test
	void plotsNeverOverlapAndStayWellApart() {
		atEverySize(g -> {
			Set<Long> centers = new HashSet<>();

			for (int system : systems(g)) {
				for (int index = 0; index < BodySpec.PER_SYSTEM; index++) {
					int body = system * BodySpec.PER_SYSTEM + index;

					for (CubeFace face : CubeFace.values()) {
						int x = g.originX(body, face), z = g.originZ(body);
						assertTrue(centers.add(((long) x << 32) | (z & 0xFFFFFFFFL)), "two faces share a plot");
						assertEquals(0, x % 16, "planet center must sit on a chunk corner");
						assertEquals(0, z % 16, "planet center must sit on a chunk corner");
					}
				}

				for (int k = 0; k < OrbitingPlot.PER_SYSTEM; k++) {
					int n = system * OrbitingPlot.PER_SYSTEM + k;
					assertTrue(centers.add(((long) g.orbitingOriginX(n) << 32) | (g.orbitingOriginZ(n) & 0xFFFFFFFFL)), "a belt plot shares a plot");
				}
			}

			// The biggest planet and its sky still leave a gap wider than any render distance (32 chunks
			// = 512 blocks) between neighboring plots.
			assertTrue(g.plotSize() - 2 * reach(g.scale()) >= 1024, "at " + g);
		});
	}

	@Test
	void groundLevelIsTheSameWorldHeightOnEveryPlanet() {
		for (int halfWidth : new int[] {16, 64, 128, 512, PlotLayout.MAX_HALF_WIDTH}) {
			FaceTransform t = PlotLayout.Geometry.of(1).faceTransform(3, CubeFace.NEG_Z, halfWidth);
			// The nominal surface is halfWidth above the center; that must always be world Y 64.
			assertEquals(PlotLayout.SURFACE_Y, t.originY() + halfWidth);
		}
	}

	@Test
	void spacesAreCubesAboveTheGalaxyOverItsCircle() {
		atEverySize(g -> {
			long room = g.cubeSystems();
			assertTrue(room >= g.cornerSystems() || room >= dev.outercraft.galaxy.Galaxy.TARGET, "room for " + room + " systems' spaces at " + g);
			int largest = (int) Math.ceil(SystemGenerator.largestRegion(g.scale(), g.orbits()));
			Set<Long> centers = new HashSet<>();
			int last = g.systemRoom() - 1;

			for (int system : new int[] {0, 1, 2, 3, last / 2, last}) {
				int star = system == 0 ? SystemGenerator.STAR : PlotLayout.OTHER_STAR;

				for (int index = 0; index < BodySpec.PER_SYSTEM; index++) {
					if (index == star) {
						continue;
					}

					int number = system * BodySpec.PER_SYSTEM + index;
					int[] o = g.spaceOrigin(system, index);
					assertTrue(centers.add(((long) o[0] << 40) ^ ((long) o[1] << 20) ^ o[2]));
					double h = g.cube() / 2.0;

					// Every corner of its cube over the circle, above the galaxy, below where entities' keys wrap.
					for (int sx = -1; sx <= 1; sx += 2) {
						for (int sz = -1; sz <= 1; sz += 2) {
							assertTrue(Interstellar.over(o[0] + sx * h, o[2] + sz * h), "over the circle at " + g);
						}
					}

					assertTrue(o[1] - h >= PlotLayout.SPACE_FLOOR && o[1] - h > Interstellar.TOP && o[1] + h < 8_388_608, "y at " + g);
					assertEquals(-1, g.bodyIndexAt(o[0], o[2]), "a space must not also be a face plot");

					// The body's largest region, and a render distance more, is its own.
					int d = largest + 512;
					for (int[] corner : new int[][] {{0, 0, 0}, {d, d, d}, {-d, -d, -d}, {d, -d, d}, {-d, d, -d}}) {
						assertEquals(number, g.spaceBodyIndexAt(o[0] + corner[0], o[1] + corner[1], o[2] + corner[2]), "cube " + index + " of " + system + " at " + g);
					}

					// Not between the stars.
					assertTrue(!Interstellar.isIn(o[0], o[1], o[2]));
				}
			}

			// No space below them, and none for a star.
			assertEquals(-1, g.spaceBodyIndexAt(100, 1000, 100));
			assertEquals(-1, g.spaceBodyIndexAt(100, (int) Interstellar.TOP, 100));
		});
	}

	@Test
	void homesBodiesFitTheirCubes() {
		for (double scale : new double[] {0.25, 1, 3, 10}) {
			for (double orbits : new double[] {0.5, 1, 1.5}) {
				for (long seed = 0; seed < 12; seed++) {
					Universe home = Universe.forSeed(seed, scale, orbits, SystemGenerator.RULES_CURRENT);
					PlotLayout.Geometry g = home.geometry();

					for (BodySpec body : home.bodies()) {
						if (!body.isStar()) {
							assertTrue(Universe.influenceRadius(body) + 512 < g.homeCube() / 2.0, body.name() + "'s region in its cube at " + g);
						}
					}
				}
			}
		}
	}

	@Test
	void unsupportedPlanetSizesAreRejected() {
		assertThrows(IllegalArgumentException.class, () -> PlotLayout.checkHalfWidth(8));
		assertThrows(IllegalArgumentException.class, () -> PlotLayout.checkHalfWidth(100));
		assertThrows(IllegalArgumentException.class, () -> PlotLayout.checkHalfWidth(PlotLayout.MAX_HALF_WIDTH + 16));
		assertThrows(IllegalArgumentException.class, () -> new BodySpec(0, "Too bumpy", 64, 1L, 40));
	}
}
