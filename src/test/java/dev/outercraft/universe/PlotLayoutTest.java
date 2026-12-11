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
	private static final int[] BODIES = {0, 1, 2, 17, 2047, 2048, 2049, 5000};
	private static final int WORLD_LIMIT = 29_999_984;

	/** Runs a check with the layout of every world size the slider offers, and the widest orbits at a few. */
	private static void atEverySize(Consumer<PlotLayout.Geometry> check) {
		for (double scale : WorldScale.STEPS) {
			check.accept(PlotLayout.Geometry.of(scale));
		}

		for (double scale : new double[] {1, 5, 10}) {
			check.accept(PlotLayout.Geometry.of(scale, 1.5));
		}
	}

	/** How far from a body's center its face maps can ever be used: the ceiling of the biggest body a world of this size can have. */
	private static int reach(double scale) {
		return (int) Math.ceil(BodySpec.ceilingRadius(WorldScale.halfWidth(WorldScale.LARGEST_BASE_HALF_WIDTH, scale)));
	}

	@Test
	void orbitingPlotsAreAGridOfTheirOwnInsideTheWorld() {
		atEverySize(g -> {
			int reach = OrbitingPlot.reachFor(g.scale());
			assertTrue(g.orbitingCenterY() - reach >= g.minY() && g.orbitingCenterY() + reach < g.maxY(), "a cluster fits the world's height at " + g);
			assertTrue(g.plotSize() >= 2 * reach + 1024, "clusters are a render distance apart at " + g);
			int last = g.orbitingColumns() * g.orbitingRows() - 1;

			for (int index : new int[] {0, 1, 63, 64, 65, 200, 4000, last}) {
				int x = g.orbitingOriginX(index), z = g.orbitingOriginZ(index);
				assertEquals(index, g.orbitingIndexAt(x, z));
				assertTrue(-x + g.plotSize() / 2 < WORLD_LIMIT && z + g.plotSize() / 2 < WORLD_LIMIT, "inside the world at " + g);

				// Nothing else claims any of it.
				for (int[] corner : new int[][] {{x - reach, z - reach}, {x + reach, z + reach}, {x - reach, z + reach}, {x + reach, z - reach}}) {
					assertEquals(index, g.orbitingIndexAt(corner[0], corner[1]), "corner of plot " + index);
					assertEquals(-1, g.bodyIndexAt(corner[0], corner[1]));
					assertEquals(-1, g.spaceBodyIndexAt(corner[0], g.orbitingCenterY(), corner[1]));
					assertTrue(!Interstellar.isIn(corner[0], corner[1]));
				}
			}

			// Room for far more than the stars that can be flown to, each with its belt and clusters.
			assertTrue((long) g.orbitingColumns() * g.orbitingRows() > 100_000, "belt plots at " + g);
		});

		PlotLayout.Geometry g = PlotLayout.Geometry.of(1);
		assertEquals(-1, g.orbitingIndexAt(5, 5));
		assertEquals(-1, g.orbitingIndexAt(-5, -5));
	}

	@Test
	void theOriginalSizeKeepsTheLayoutWorldsAlwaysHad() {
		PlotLayout.Geometry g = PlotLayout.Geometry.of(1);
		assertEquals(4096, g.plotSize());
		assertEquals(-448, g.minY());
		assertEquals(384, g.maxY());
		assertEquals(262144, g.spacePlotSize());
		assertEquals(196608, g.spaceOriginY());
		assertEquals(120000, g.spaceRadius());
		assertEquals(64, g.spaceColumns());
		// Home's belt plots stay where they always were: the first row.
		assertEquals(-2048, g.orbitingOriginX(0));
		assertEquals(2048, g.orbitingOriginZ(0));
		assertEquals(-6144, g.orbitingOriginX(1));
	}

	@Test
	void everyPlotCenterMapsBackToItsBodyAndFace() {
		atEverySize(g -> {
			for (int body : BODIES) {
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
		});
	}

	@Test
	void plotsNeverOverlapAndStayWellApart() {
		atEverySize(g -> {
			Set<Long> centers = new HashSet<>();

			for (int body : BODIES) {
				for (CubeFace face : CubeFace.values()) {
					int x = g.originX(body, face), z = g.originZ(body);
					assertTrue(centers.add(((long) x << 32) | (z & 0xFFFFFFFFL)), "two faces share a plot");
					assertEquals(0, x % 16, "planet center must sit on a chunk corner");
					assertEquals(0, z % 16, "planet center must sit on a chunk corner");
					assertTrue(x + g.plotSize() < WORLD_LIMIT && z + g.plotSize() < WORLD_LIMIT, "plots must stay inside the world border");
				}
			}

			// The biggest planet and its sky still leave a gap wider than any render distance (32 chunks
			// = 512 blocks) between neighboring plots.
			assertTrue(g.plotSize() - 2 * reach(g.scale()) >= 1024, "at " + g);
		});
	}

	@Test
	void outsideTheLayoutIsNobodysPlot() {
		PlotLayout.Geometry g = PlotLayout.Geometry.of(1);
		assertEquals(-1, g.bodyIndexAt(-1, 100));
		assertEquals(-1, g.bodyIndexAt(100, -1));
		assertEquals(-1, g.bodyIndexAt(100, 2048 * g.plotSize()));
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
	void homesSpacesAreWhereTheyWereAndHomesStarHasNone() {
		atEverySize(g -> {
			int radius = g.spaceRadius();

			for (int index = 0; index < BodySpec.PER_SYSTEM; index++) {
				int[] o = g.spaceOrigin(0, index);
				int expected = index == SystemGenerator.STAR ? -1 : index;
				assertEquals(expected, g.spaceBodyIndexAt(o[0], o[1], o[2]));
				assertEquals(expected, g.spaceBodyIndexAt(o[0] + radius, o[1] - 50_000, o[2] - radius));
				// The whole column is the body's, at any height.
				assertEquals(expected, g.spaceBodyIndexAt(o[0], -1000, o[2]));
				assertEquals(-1, g.bodyIndexAt(o[0], o[2]), "a space plot must not also be a face plot");
				assertTrue(o[1] - radius > g.maxY());
			}

			// Room for the whole solar system round the star.
			assertTrue(radius > SystemGenerator.reach(g.scale()), "at " + g);
		});
	}

	@Test
	void otherSystemsSpacesAreCubesStackedToTheTop() {
		atEverySize(g -> {
			// Only so many are ever used: the galaxy's stars.
			long systems = Math.min(g.cubeSystems(), dev.outercraft.galaxy.Galaxy.COUNT);
			assertTrue(systems >= 400, "room for " + systems + " systems at " + g);
			int largest = (int) Math.ceil(SystemGenerator.largestRegion(g.scale(), g.orbits()));
			Set<Long> centers = new HashSet<>();

			for (long system : new long[] {1, 2, 3, systems / 2, systems}) {
				for (int index = 1; index < BodySpec.PER_SYSTEM; index++) {
					int number = (int) system * BodySpec.PER_SYSTEM + index;
					int[] o = g.spaceOrigin((int) system, index);
					assertTrue(centers.add(((long) o[0] << 40) ^ ((long) o[1] << 20) ^ o[2]));
					assertTrue(o[0] - g.cube() / 2 >= 0 && o[0] + g.cube() / 2 <= WORLD_LIMIT, "x inside the world at " + g);
					assertTrue(-o[2] + g.cube() / 2 <= WORLD_LIMIT && -o[2] - g.cube() / 2 >= g.homeSpaceDepth(), "z past home's rows at " + g);
					assertTrue(o[1] - g.cube() / 2 > g.maxY() && o[1] + g.cube() / 2 <= PlotLayout.TOP, "y above the world, under the top at " + g);

					// The body's largest region, and a render distance more, is its own.
					int d = largest + 512;
					for (int[] corner : new int[][] {{0, 0, 0}, {d, d, d}, {-d, -d, -d}, {d, -d, d}, {-d, d, -d}}) {
						assertEquals(number, g.spaceBodyIndexAt(o[0] + corner[0], o[1] + corner[1], o[2] + corner[2]), "cube " + index + " of " + system + " at " + g);
					}
				}
			}

			// The star's place is never a cube's.
			assertEquals(-1, g.spaceBodyIndexAt(100, g.spaceOriginY(), 100));
			assertEquals(-1, g.spaceBodyIndexAt(-100, g.spaceOriginY(), -100));
		});
	}

	@Test
	void unsupportedPlanetSizesAreRejected() {
		assertThrows(IllegalArgumentException.class, () -> PlotLayout.checkHalfWidth(8));
		assertThrows(IllegalArgumentException.class, () -> PlotLayout.checkHalfWidth(100));
		assertThrows(IllegalArgumentException.class, () -> PlotLayout.checkHalfWidth(PlotLayout.MAX_HALF_WIDTH + 16));
		assertThrows(IllegalArgumentException.class, () -> new BodySpec(0, "Too bumpy", 64, 1L, 40));
	}
}
