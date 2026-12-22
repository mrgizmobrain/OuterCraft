package dev.outercraft.universe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;

class EndPortalCoreTest {
	@BeforeAll
	static void bootstrap() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Test
	void aFewEyesAlreadyIn() {
		for (long seed = 1; seed < 40; seed++) {
			BodySpec moon = new BodySpec(SystemGenerator.HOME_MOON, "Moon", 48, seed, 0);
			int eyes = 0;

			for (int x = -2; x <= 2; x++) {
				for (int z = -2; z <= 2; z++) {
					boolean ring = Math.abs(x) == 2 && Math.abs(z) <= 1 || Math.abs(z) == 2 && Math.abs(x) <= 1;

					if (ring && EndPortalCore.hasEye(moon, x, z)) {
						eyes++;
					}
				}
			}

			assertEquals(EndPortalCore.EYES_IN, eyes, "seed " + seed);
		}
	}

	@Test
	void onlyInTheHomeMoon() {
		assertTrue(EndPortalCore.holdsIt(new BodySpec(SystemGenerator.HOME_MOON, "Moon", 48, 1L, 0)));
		assertFalse(EndPortalCore.holdsIt(new BodySpec(SystemGenerator.HOME, "Home", 192, 1L, 0)));
	}

	/**
	 * In the round core (since 2026-12-21), at every size Pebble comes in: the frame's ring and two blocks over it and its
	 * middle are inside the ball and clear, so it can be stood on and gone through; the heart, the spokes and their collars
	 * are there.
	 */
	@Test
	void theOrreryFitsTheBall() {
		for (int half : new int[] {16, 48, 64, 96, 160, 320}) {
			BodySpec moon = new BodySpec(SystemGenerator.HOME_MOON, "Moon", half, 7L, 0);
			int h = EndPortalCore.height(moon), core = moon.coreHalfWidth();
			int frames = 0;

			for (int x = -2; x <= 2; x++) {
				for (int z = -2; z <= 2; z++) {
					boolean ring = Math.abs(x) == 2 && Math.abs(z) <= 1 || Math.abs(z) == 2 && Math.abs(x) <= 1;

					if (!ring && (Math.abs(x) > 1 || Math.abs(z) > 1)) {
						continue;
					}

					assertTrue(dev.outercraft.worldgen.PlanetTerrain.inCore(moon, x, h, z), half + ": the frame's cell " + x + ", " + z + " inside the ball");
					frames += ring && EndPortalCore.roomAt(moon, x, h, z) != null ? 1 : 0;

					for (int up = 1; up <= 2; up++) {
						assertTrue(dev.outercraft.worldgen.PlanetTerrain.inCore(moon, x, h + up, z) && EndPortalCore.roomAt(moon, x, h + up, z) == null,
								half + ": open over the frame at " + x + ", " + (h + up) + ", " + z);
					}
				}
			}

			assertEquals(12, frames, half + ": the whole frame");
			assertEquals(net.minecraft.world.level.block.Blocks.CRYING_OBSIDIAN, EndPortalCore.roomAt(moon, 0, 0, 0).getBlock());
			assertEquals(net.minecraft.world.level.block.Blocks.PURPUR_PILLAR, EndPortalCore.roomAt(moon, core - 2, 0, 0).getBlock(), half + ": a spoke to the wall");
			assertEquals(net.minecraft.world.level.block.Blocks.END_STONE_BRICKS, EndPortalCore.roomAt(moon, -core + 1, 2, 0).getBlock(), half + ": its collar");
			// Round the middle of a block, as the frame is: the same either way along each axis.
			for (int d = 1; d < core - 2; d++) {
				assertEquals(EndPortalCore.roomAt(moon, d, -1, 0), EndPortalCore.roomAt(moon, -d, -1, 0), half + ": even along x at " + d);
				assertEquals(EndPortalCore.roomAt(moon, 1, -d, 1) == null, EndPortalCore.roomAt(moon, -1, -d, -1) == null, half + ": even down at " + d);
			}
		}
	}

	@Test
	void floatingInTheMiddleOfTheCore() {
		BodySpec moon = new BodySpec(SystemGenerator.HOME_MOON, "Moon", 96, 1L, 0);
		int core = moon.coreHalfWidth();
		// Inside the chamber, and its ring of 5 by 5 within the top face's own share of it there.
		assertTrue(EndPortalCore.height(moon) < core);
		assertTrue(EndPortalCore.height(moon) + 0.5 >= 2.5);
	}
}
