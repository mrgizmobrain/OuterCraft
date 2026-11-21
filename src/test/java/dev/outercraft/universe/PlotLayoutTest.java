package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import java.util.function.DoubleConsumer;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

class PlotLayoutTest {
	private static final int[] BODIES = {0, 1, 2, 17, 2047, 2048, 2049, 5000};
	private static final int WORLD_LIMIT = 29_999_984;

	/** Runs a check with the layout of every world size the slider offers, then puts the 1x layout back. */
	private static void atEverySize(DoubleConsumer check) {
		try {
			for (double scale : WorldScale.STEPS) {
				PlotLayout.use(PlotLayout.Geometry.of(scale));
				check.accept(scale);
			}
		} finally {
			PlotLayout.use(PlotLayout.Geometry.of(1));
		}
	}

	/** How far from a body's center its face maps can ever be used: the ceiling of the biggest body a world of this size can have. */
	private static int reach(double scale) {
		return (int) Math.ceil(BodySpec.ceilingRadius(WorldScale.halfWidth(WorldScale.LARGEST_BASE_HALF_WIDTH, scale)));
	}

	@Test
	void orbitingPlotsHaveARegionOfTheirOwnInsideTheWorld() {
		atEverySize(scale -> {
			PlotLayout.Geometry g = PlotLayout.geometry();
			int reach = OrbitingPlot.reachFor(scale);
			assertTrue(g.orbitingCenterY() - reach >= g.minY() && g.orbitingCenterY() + reach < g.maxY(), "a cluster fits the world's height at " + scale + "x");
			assertTrue(PlotLayout.plotSize() >= 2 * reach + 1024, "clusters are a render distance apart at " + scale + "x");

			for (int index : new int[] {0, 1, 63, 64, 65, 200, 4000}) {
				int x = PlotLayout.orbitingOriginX(index), z = PlotLayout.orbitingOriginZ(index);
				assertEquals(index, PlotLayout.orbitingIndexAt(x, z));
				// Nothing else claims any of it.
				for (int[] corner : new int[][] {{x - reach, z - reach}, {x + reach, z + reach}, {x - reach, z + reach}, {x + reach, z - reach}}) {
					assertEquals(index, PlotLayout.orbitingIndexAt(corner[0], corner[1]), "corner of plot " + index);
					assertEquals(-1, PlotLayout.bodyIndexAt(corner[0], corner[1]));
					assertEquals(-1, PlotLayout.spaceBodyIndexAt(corner[0], corner[1]));
				}
			}
		});

		assertEquals(-1, PlotLayout.orbitingIndexAt(5, 5));
		assertEquals(-1, PlotLayout.orbitingIndexAt(-5, -5));
	}

	@Test
	void theOriginalSizeKeepsTheLayoutWorldsAlwaysHad() {
		PlotLayout.Geometry g = PlotLayout.Geometry.of(1);
		assertEquals(new PlotLayout.Geometry(4096, -448, 384, 262144, 196608, 120000, 64), g);
	}

	@Test
	void everyPlotCenterMapsBackToItsBodyAndFace() {
		atEverySize(scale -> {
			for (int body : BODIES) {
				for (CubeFace face : CubeFace.values()) {
					int x = PlotLayout.originX(body, face), z = PlotLayout.originZ(body);
					assertEquals(body, PlotLayout.bodyIndexAt(x, z));
					assertEquals(face, PlotLayout.faceAt(x));

					// Also true at the far corners of the area a face can ever use.
					int reach = reach(scale);
					assertEquals(body, PlotLayout.bodyIndexAt(x - reach, z + reach), "at " + scale + "x");
					assertEquals(face, PlotLayout.faceAt(x + reach), "at " + scale + "x");
				}
			}
		});
	}

	@Test
	void plotsNeverOverlapAndStayWellApart() {
		atEverySize(scale -> {
			Set<Long> centers = new HashSet<>();

			for (int body : BODIES) {
				for (CubeFace face : CubeFace.values()) {
					int x = PlotLayout.originX(body, face), z = PlotLayout.originZ(body);
					assertTrue(centers.add(((long) x << 32) | (z & 0xFFFFFFFFL)), "two faces share a plot");
					assertEquals(0, x % 16, "planet center must sit on a chunk corner");
					assertEquals(0, z % 16, "planet center must sit on a chunk corner");
					assertTrue(x + PlotLayout.plotSize() < WORLD_LIMIT && z + PlotLayout.plotSize() < WORLD_LIMIT, "plots must stay inside the world border");
				}
			}

			// The biggest planet and its sky still leave a gap wider than any render distance (32 chunks
			// = 512 blocks) between neighboring plots.
			assertTrue(PlotLayout.plotSize() - 2 * reach(scale) >= 1024, "at " + scale + "x");
		});
	}

	@Test
	void outsideTheLayoutIsNobodysPlot() {
		assertEquals(-1, PlotLayout.bodyIndexAt(-1, 100));
		assertEquals(-1, PlotLayout.bodyIndexAt(100, -1));
		assertEquals(-1, PlotLayout.bodyIndexAt(100, 2048 * PlotLayout.plotSize()));
	}

	@Test
	void groundLevelIsTheSameWorldHeightOnEveryPlanet() {
		for (int halfWidth : new int[] {16, 64, 128, 512, PlotLayout.MAX_HALF_WIDTH}) {
			FaceTransform t = PlotLayout.faceTransform(3, CubeFace.NEG_Z, halfWidth);
			// The nominal surface is halfWidth above the center; that must always be world Y 64.
			assertEquals(PlotLayout.SURFACE_Y, t.originY() + halfWidth);
		}
	}

	@Test
	void spacePlotsAreFoundAgainAndSitWhollyAboveTheWorld() {
		atEverySize(scale -> {
			int radius = PlotLayout.spaceRadius();

			for (int index : new int[] {0, 1, 13, 14, 63, 64, 200}) {
				int x = PlotLayout.spaceOriginX(index), z = PlotLayout.spaceOriginZ(index);
				assertEquals(index, PlotLayout.spaceBodyIndexAt(x, z));
				assertEquals(index, PlotLayout.spaceBodyIndexAt(x + radius, z - radius));
				assertEquals(index, PlotLayout.spaceBodyIndexAt(x - radius, z + radius));
				assertEquals(-1, PlotLayout.bodyIndexAt(x, z), "a space plot must not also be a face plot");
				assertTrue(x + radius < WORLD_LIMIT, "space plots must stay inside the world border at " + scale + "x");
			}

			assertEquals(-1, PlotLayout.spaceBodyIndexAt(100, 100));
			assertEquals(-1, PlotLayout.spaceBodyIndexAt(-100, -100));
			assertTrue(PlotLayout.spaceOriginY() - radius > PlotLayout.maxY());
			// Room for the whole solar system round the star.
			assertTrue(radius > SystemGenerator.reach(scale), "at " + scale + "x");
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
