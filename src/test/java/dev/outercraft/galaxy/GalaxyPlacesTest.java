package dev.outercraft.galaxy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;

import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

/** Where other galaxies are in the End (Phase 7f). */
class GalaxyPlacesTest {
	private static final long SEED = 99;

	@Test
	void numbersAndCellsRoundTrip() {
		Set<String> seen = new HashSet<>();

		for (int n = 1; n <= 5000; n++) {
			int[] cell = GalaxyPlaces.cell(n);
			assertTrue(seen.add(cell[0] + "," + cell[1]), "one galaxy a cell");
			assertEquals(n, GalaxyPlaces.number(cell[0], cell[1]), "cell " + cell[0] + "," + cell[1]);
		}

		assertEquals(0, GalaxyPlaces.number(0, 0), "home's at the middle");
		// The first ring is round home's island.
		for (int n = 1; n <= 8; n++) {
			int[] cell = GalaxyPlaces.cell(n);
			assertEquals(1, Math.max(Math.abs(cell[0]), Math.abs(cell[1])));
		}
	}

	@Test
	void glowsApartAndFoundWhereTheyAre() {
		Vector3d a = new Vector3d(), b = new Vector3d();

		for (int n = 1; n <= 400; n++) {
			GalaxyPlaces.place(SEED, n, a);
			assertTrue(Math.hypot(a.x, a.z) > 2500, "out past home's island and its first outer islands: " + n);
			assertEquals(n, GalaxyPlaces.within(SEED, a.x, a.y, a.z));
			assertEquals(n, GalaxyPlaces.within(SEED, a.x + GalaxyPlaces.ZONE * 0.9, a.y, a.z));
			assertEquals(0, GalaxyPlaces.within(SEED, a.x + GalaxyPlaces.ZONE * 1.1, a.y, a.z));
			assertEquals(n, GalaxyPlaces.nearest(a.x, a.z));

			for (int m = n + 1; m <= 400; m++) {
				GalaxyPlaces.place(SEED, m, b);
				assertTrue(a.distance(b) > GalaxyPlaces.APART - 2 * GalaxyPlaces.NUDGE - 1, n + " and " + m);
			}
		}

		assertEquals(0, GalaxyPlaces.within(SEED, 0, GalaxyPlaces.HEIGHT, 0), "home's island is no galaxy's glow");
	}
}
