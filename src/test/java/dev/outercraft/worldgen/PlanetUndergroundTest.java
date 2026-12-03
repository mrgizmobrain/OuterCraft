package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

class PlanetUndergroundTest {
	private static final Universe UNIVERSE = Universe.forSeed(20261117L);
	private static final BodySpec CRADLE = UNIVERSE.home();
	private static final PlanetUnderground UNDER = PlanetUnderground.of(CRADLE);

	@Test
	void aSensibleShareOfTheInsideIsCave() {
		int r = CRADLE.halfWidth(), caves = 0, total = 0, mouths = 0, surface = 0;

		// The top face's pyramid: depth below the nominal surface, from just under the ground to the core.
		for (int x = -60; x < 60; x += 2) {
			for (int z = -60; z < 60; z += 2) {
				for (int ly = CRADLE.coreHalfWidth(); ly < r; ly++) {
					boolean cave = UNDER.isCave(x, ly, z, r - 1 - ly, ly, false);
					caves += cave ? 1 : 0;
					total++;

					if (ly == r - 1) {
						mouths += cave ? 1 : 0;
						surface++;
					}
				}
			}
		}

		double share = caves / (double) total;
		System.out.printf("Cave share %.3f; surface holes %.4f%n", share, mouths / (double) surface);
		assertTrue(share > 0.03 && share < 0.15, "cave share " + share);
		assertTrue(mouths > 0 && mouths < surface * 0.03, "cave mouths at " + mouths + " of " + surface + " surface cells");
	}

	@Test
	void noCavesWhereThreeFacesMeetAndFewAlongBoundariesNearCorners() {
		int r = CRADLE.halfWidth();
		// Along the line from the middle out to the top-east-south corner, and up to two blocks off it: no caves at all.
		int near = 0;

		for (int t = CRADLE.coreHalfWidth(); t < r; t++) {
			for (int dx = -2; dx <= 2; dx++) {
				for (int dz = -2; dz <= 2; dz++) {
					if (UNDER.isCave(t + dx, t, t + dz, r - 1 - t, t, false)) {
						near++;
					}
				}
			}
		}

		assertTrue(near == 0, near + " cave cells right where three faces meet");
		// The share of the usual caves allowed: all of them in the middle of a face and along an edge far from a corner;
		// none on the corner's line; few on a boundary near the corner; more off it.
		assertTrue(PlanetUnderground.cornerShare(0.5, r - 20, 0.5) == 1, "middle of a face");
		assertTrue(PlanetUnderground.cornerShare(r - 20, r - 20, 0.5) == 1, "along an edge, far from a corner");
		assertTrue(PlanetUnderground.cornerShare(r - 20, r - 20, r - 20) == 0, "a corner's line");
		double onBoundary = PlanetUnderground.cornerShare(r - 20, r - 20, r - 40), offIt = PlanetUnderground.cornerShare(r - 20, r - 26, r - 40);
		System.out.printf("Near a corner, caves allowed on a boundary %.2f, six blocks off it %.2f%n", onBoundary, offIt);
		assertTrue(onBoundary < 0.2 && offIt > 0.8, "on a boundary near a corner " + onBoundary + ", off it " + offIt);
	}

	@Test
	void lakeBedsStaySealedAndCavesReachTheCore() {
		int r = CRADLE.halfWidth();

		for (int x = -60; x < 60; x++) {
			for (int z = -60; z < 60; z++) {
				for (int depth = 0; depth < 8; depth++) {
					assertFalse(UNDER.isCave(x, r - 10 - depth, z, depth, r - 10 - depth, true), "lake bed opened at " + x + " " + z);
				}
			}
		}

		// Since 6d caves run on into the hollow core where they would anyway: some reach its walls.
		int reaching = 0;

		for (int x = -60; x < 60; x++) {
			for (int z = -60; z < 60; z++) {
				int ly = CRADLE.coreHalfWidth();
				reaching += UNDER.isCave(x, ly, z, r - ly, ly, false) ? 1 : 0;
			}
		}

		assertTrue(reaching > 0, "no caves reach the core");
	}

	@Test
	void oresSitAtTheirDepths() {
		int r = CRADLE.halfWidth();
		Map<PlanetUnderground.Ore, int[]> found = new EnumMap<>(PlanetUnderground.Ore.class);
		int stone = 0;

		for (int x = -64; x < 64; x++) {
			for (int z = -64; z < 64; z += 2) {
				for (int ly = CRADLE.coreHalfWidth(); ly < r - 4; ly++) {
					double share = UNDER.depthShare(ly);
					PlanetUnderground.Ore ore = UNDER.oreAt(x, ly, z, share);
					stone++;

					if (ore != null) {
						int[] counts = found.computeIfAbsent(ore, o -> new int[3]);
						counts[share < 0.33 ? 0 : share < 0.66 ? 1 : 2]++;
					}
				}
			}
		}

		StringBuilder report = new StringBuilder();
		found.forEach((ore, c) -> report.append(ore).append(" top/middle/bottom ").append(c[0]).append('/').append(c[1]).append('/').append(c[2]).append("; "));
		System.out.println("Ores in " + stone + " cells: " + report);

		for (PlanetUnderground.Ore ore : PlanetUnderground.Ore.values()) {
			// Ancient debris is only on scorched worlds (HotWorldsTest).
			assertTrue(found.containsKey(ore) != (ore == PlanetUnderground.Ore.ANCIENT_DEBRIS), ore + (ore == PlanetUnderground.Ore.ANCIENT_DEBRIS ? " should not" : " never") + " appear: " + report);
		}

		int[] coal = found.get(PlanetUnderground.Ore.COAL), diamond = found.get(PlanetUnderground.Ore.DIAMOND);
		assertTrue(coal[0] > coal[2], "coal should be mostly near the top: " + report);
		assertTrue(diamond[0] == 0 && diamond[1] == 0, "diamonds only near the core: " + report);
		int all = found.values().stream().mapToInt(c -> c[0] + c[1] + c[2]).sum();
		double share = all / (double) stone;
		assertTrue(share > 0.01 && share < 0.06, "ore makes up " + share + " of the rock");
	}

	@Test
	void caveOreAndPatchLayoutIsTheSameEveryTime() {
		PlanetUnderground again = new PlanetUnderground(CRADLE);

		for (int i = 0; i < 2000; i++) {
			int x = i * 7 % 200 - 100, y = i * 13 % 100, z = i * 29 % 200 - 100;
			double share = UNDER.depthShare(y);
			assertTrue(UNDER.isCave(x, y, z, 40, y, false) == again.isCave(x, y, z, 40, y, false));
			assertTrue(UNDER.oreAt(x, y, z, share) == again.oreAt(x, y, z, share));
			assertTrue(UNDER.patchAt(x, y, z, share) == again.patchAt(x, y, z, share));
		}
	}
}
