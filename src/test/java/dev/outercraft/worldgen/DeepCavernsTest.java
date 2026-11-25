package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.Noise3;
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

	/** The caverns' noise filled in from its lattice is close to the noise itself (it is smooth over 4 blocks). */
	@Test
	void theLatticeFollowsTheNoise() {
		Noise3 cavern = new Noise3(BIG.seed() ^ 0xDEE9_CA7EL);
		double worst = 0;

		for (int x = -300; x < 300; x += 7) {
			for (int y = 0; y < 400; y += 11) {
				for (int z = -300; z < 300; z += 13) {
					double exact = cavern.fbm((x + 0.5) / PlanetUnderground.CAVERN_SCALE, (y + 0.5) / PlanetUnderground.CAVERN_SCALE * 1.5, (z + 0.5) / PlanetUnderground.CAVERN_SCALE, 2);
					worst = Math.max(worst, Math.abs(exact - UNDER.cavernNoise(x + 0.5, y + 0.5, z + 0.5)));
				}
			}
		}

		assertTrue(worst < 0.02, "filled in from the lattice, the noise is off by up to " + worst);
	}
}
