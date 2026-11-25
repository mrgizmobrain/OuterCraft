package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.universe.BodySpec;

class DeepCavernsTest {
	/** A planet big enough for deep layers (as the biggest are in big worlds). */
	private static final BodySpec BIG = new BodySpec(0, "Big", 640, 7L, 16);
	private static final PlanetUnderground UNDER = new PlanetUnderground(BIG);
	private static final int R = BIG.halfWidth();

	@Test
	void nothingAboveTheDeepLayers() {
		for (int x = -100; x < 100; x += 3) {
			for (int z = -100; z < 100; z += 3) {
				for (int depth = 0; depth <= PlanetUnderground.PLAIN_BELOW; depth += 5) {
					assertFalse(UNDER.isCavern(x, R - 1 - depth, z, depth));
				}
			}
		}
	}

	@Test
	void hugeCavernsDeepDown() {
		int open = 0, cells = 0;

		for (int x = -200; x < 200; x += 4) {
			for (int z = -200; z < 200; z += 4) {
				for (int depth = 260; depth < 420; depth += 4) {
					cells++;
					open += UNDER.isCavern(x, R - 1 - depth, z, depth) ? 1 : 0;
				}
			}
		}

		double share = open / (double) cells;
		assertTrue(share > 0.18 && share < 0.4, "share of the deep layers open: " + share);
	}

	@Test
	void lavaLiesOnFloors() {
		int lava = 0;

		for (int x = -200; x < 200; x += 2) {
			for (int z = -200; z < 200; z += 2) {
				for (int depth = 260; depth < 420; depth++) {
					int y = R - 1 - depth;

					if (UNDER.isCavern(x, y, z, depth) && UNDER.isCavernLava(x, y, z, depth, 0, -1, 0)) {
						lava++;
						boolean floor = false;

						for (int step = 1; step <= PlanetUnderground.LAKE_DEPTH; step++) {
							floor |= !UNDER.isCavern(x, y - step, z, depth + step);
						}

						assertTrue(floor, "lava with no floor under it at " + x + " " + y + " " + z);
					}
				}
			}
		}

		assertTrue(lava > 0, "no lava lakes");
	}

	@Test
	void aSubChunkTakenForPlainHasNoCavern() {
		int plain = 0;

		for (int bx = -320; bx < 320; bx += 16) {
			for (int bz = -320; bz < 320; bz += 16) {
				int by = R - 1 - 300 - Math.floorMod(bx * 7 + bz, 64);

				if (!UNDER.noCavernIn(bx, by, bz, bx + 15, by + 15, bz + 15)) {
					continue;
				}

				plain++;

				for (int x = bx; x <= bx + 15; x++) {
					for (int y = by; y <= by + 15; y++) {
						for (int z = bz; z <= bz + 15; z++) {
							assertFalse(UNDER.isCavern(x, y, z, R - 1 - y), "a cavern in a sub-chunk taken for plain at " + x + " " + y + " " + z);
						}
					}
				}
			}
		}

		assertTrue(plain > 100, "too few sub-chunks plain: " + plain);
	}
}
