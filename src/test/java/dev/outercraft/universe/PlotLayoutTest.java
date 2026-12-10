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
		assertEquals(new PlotLayout.Geometry(4096, -448, 384, 262144, 196608, 120000, 64, 1, 1), g);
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

			PlotLayout.Cells cells = PlotLayout.cells();
			int last = dev.outercraft.galaxy.Galaxy.roomFor(scale, 1) - 1;

			// Home's bodies, and other systems' stars: the whole of the star's space is theirs (for home's, the whole square).
			for (int number : new int[] {0, 1, 13, 14, 31, 32, 64, 32 * Math.min(200, last), 32 * last}) {
				int x = PlotLayout.spaceOriginX(number), z = PlotLayout.spaceOriginZ(number);
				int d = number < BodySpec.PER_SYSTEM ? radius : (int) (radius / Math.sqrt(2));
				assertEquals(number, PlotLayout.spaceBodyIndexAt(x, z));
				assertEquals(number, PlotLayout.spaceBodyIndexAt(x + d, z - d));
				assertEquals(number, PlotLayout.spaceBodyIndexAt(x - d, z + d));
				assertEquals(number, PlotLayout.spaceBodyIndexAt(x + radius, z));
				assertEquals(number, PlotLayout.spaceBodyIndexAt(x, z - radius));
				assertEquals(-1, PlotLayout.bodyIndexAt(x, z), "a space plot must not also be a face plot");
				assertTrue(x + radius < WORLD_LIMIT && z - radius > -WORLD_LIMIT, "space plots must stay inside the world border at " + scale + "x");
			}

			// Other systems' planets and moons, in the corners of their cells.
			int half = cells.slot() / 2 - 1;

			for (int system : new int[] {1, 2, 200 % last + 1, last}) {
				for (int index = 1; index < BodySpec.PER_SYSTEM; index++) {
					int number = system * BodySpec.PER_SYSTEM + index;
					int x = PlotLayout.spaceOriginX(number), z = PlotLayout.spaceOriginZ(number);

					for (int[] corner : new int[][] {{x, z}, {x - half, z - half}, {x + half, z + half}, {x - half, z + half}, {x + half, z - half}}) {
						assertEquals(number, PlotLayout.spaceBodyIndexAt(corner[0], corner[1]), "corner plot " + index + " of system " + system + " at " + scale + "x");
					}

					// Clear of its star's space, past any render distance.
					int sx = PlotLayout.spaceOriginX(system * BodySpec.PER_SYSTEM), sz = PlotLayout.spaceOriginZ(system * BodySpec.PER_SYSTEM);
					double nx = Math.max(0, Math.abs(x - sx) - cells.slot() / 2.0), nz = Math.max(0, Math.abs(z - sz) - cells.slot() / 2.0);
					assertTrue(Math.hypot(nx, nz) >= radius + 1024, "corner plot " + index + " clear of its star's space at " + scale + "x");
				}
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
