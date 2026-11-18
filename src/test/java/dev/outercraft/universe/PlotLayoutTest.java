package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

class PlotLayoutTest {
	private static final int[] BODIES = {0, 1, 2, 17, 2047, 2048, 2049, 5000};

	@Test
	void everyPlotCentreMapsBackToItsBodyAndFace() {
		for (int body : BODIES) {
			for (CubeFace face : CubeFace.values()) {
				int x = PlotLayout.originX(body, face), z = PlotLayout.originZ(body);
				assertEquals(body, PlotLayout.bodyIndexAt(x, z));
				assertEquals(face, PlotLayout.faceAt(x));

				// Also true at the far corners of the area a face can ever use.
				int reach = PlotLayout.MAX_HALF_WIDTH + 256;
				assertEquals(body, PlotLayout.bodyIndexAt(x - reach, z + reach));
				assertEquals(face, PlotLayout.faceAt(x + reach));
			}
		}
	}

	@Test
	void plotsNeverOverlapAndStayWellApart() {
		Set<Long> centres = new HashSet<>();

		for (int body : BODIES) {
			for (CubeFace face : CubeFace.values()) {
				int x = PlotLayout.originX(body, face), z = PlotLayout.originZ(body);
				assertTrue(centres.add(((long) x << 32) | (z & 0xFFFFFFFFL)), "two faces share a plot");
				assertEquals(0, x % 16, "planet centre must sit on a chunk corner");
				assertEquals(0, z % 16, "planet centre must sit on a chunk corner");
				assertTrue(x < 8_000_000 && z < 8_400_000, "plots must stay well inside the world border");
			}
		}

		// The biggest planet plus its 256-block shell of sky still leaves a gap far wider than any
		// render distance (32 chunks = 512 blocks) between neighbouring plots.
		int used = 2 * (PlotLayout.MAX_HALF_WIDTH + 256);
		assertTrue(PlotLayout.PLOT_SIZE - used >= 2048);
	}

	@Test
	void outsideTheLayoutIsNobodysPlot() {
		assertEquals(-1, PlotLayout.bodyIndexAt(-1, 100));
		assertEquals(-1, PlotLayout.bodyIndexAt(100, -1));
		assertEquals(-1, PlotLayout.bodyIndexAt(100, 2048 * PlotLayout.PLOT_SIZE));
	}

	@Test
	void groundLevelIsTheSameWorldHeightOnEveryPlanet() {
		for (int halfWidth : new int[] {16, 64, 128, 512}) {
			FaceTransform t = PlotLayout.faceTransform(3, CubeFace.NEG_Z, halfWidth);
			// The nominal surface is halfWidth above the centre; that must always be world Y 64.
			assertEquals(PlotLayout.SURFACE_Y, t.originY() + halfWidth);
			assertTrue(t.originY() >= PlotLayout.MIN_Y, "planet centre below the bottom of the world");
		}
	}

	@Test
	void spacePlotsAreFoundAgainAndSitWhollyAboveTheWorld() {
		for (int index : new int[] {0, 1, 63, 64, 200}) {
			int x = PlotLayout.spaceOriginX(index), z = PlotLayout.spaceOriginZ(index);
			assertEquals(index, PlotLayout.spaceBodyIndexAt(x, z));
			assertEquals(index, PlotLayout.spaceBodyIndexAt(x + PlotLayout.SPACE_RADIUS, z - PlotLayout.SPACE_RADIUS));
			assertEquals(index, PlotLayout.spaceBodyIndexAt(x - PlotLayout.SPACE_RADIUS, z + PlotLayout.SPACE_RADIUS));
			assertEquals(-1, PlotLayout.bodyIndexAt(x, z), "a space plot must not also be a face plot");
		}

		assertEquals(-1, PlotLayout.spaceBodyIndexAt(100, 100));
		assertEquals(-1, PlotLayout.spaceBodyIndexAt(-100, -100));
		assertTrue(PlotLayout.SPACE_ORIGIN_Y - PlotLayout.SPACE_RADIUS > PlotLayout.MAX_Y);
	}

	@Test
	void unsupportedPlanetSizesAreRejected() {
		assertThrows(IllegalArgumentException.class, () -> PlotLayout.checkHalfWidth(8));
		assertThrows(IllegalArgumentException.class, () -> PlotLayout.checkHalfWidth(100));
		assertThrows(IllegalArgumentException.class, () -> PlotLayout.checkHalfWidth(1024));
		assertThrows(IllegalArgumentException.class, () -> new BodySpec(0, "Too bumpy", 64, 1L, 40));
	}
}
