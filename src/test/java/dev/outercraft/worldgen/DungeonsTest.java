package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

class DungeonsTest {
	/** The share of dungeons with creepers in a body's faces, sampled across them. */
	private static double creeperShareOn(BodySpec body) {
		int creepers = 0, rooms = 0, r = body.halfWidth();

		for (CubeFace face : CubeFace.values()) {
			FaceTransform map = body.faceTransform(face);

			for (int x = -r + 1; x < r; x += 7) {
				for (int z = -r + 1; z < r; z += 11) {
					rooms++;

					if (Dungeons.creeper(12345L, map.originX() + x, (x * 31 + z) % 120 - 60, map.originZ() + z)) {
						creepers++;
					}
				}
			}
		}

		return creepers / (double) rooms;
	}

	/** About two thirds on the home planet, about a third elsewhere (here its moon). */
	@Test
	void twoThirdsOnCradleAThirdElsewhere() {
		Universe universe = Universe.layout();
		BodySpec home = universe.home();
		BodySpec other = universe.bodies().stream().filter(b -> b != home && b.hasSurface()).findFirst().orElseThrow();
		assertEquals(Dungeons.HOME_CREEPER_SHARE, creeperShareOn(home), 0.03);
		assertEquals(Dungeons.CREEPER_SHARE, creeperShareOn(other), 0.03);
	}

	@Test
	void theSameRoomAlwaysAgrees() {
		for (int i = 0; i < 50; i++) {
			assertEquals(Dungeons.creeper(99L, i * 13, -20, i * 5), Dungeons.creeper(99L, i * 13, -20, i * 5));
		}
	}
}
