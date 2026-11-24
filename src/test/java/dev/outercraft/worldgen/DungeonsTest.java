package dev.outercraft.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DungeonsTest {
	@Test
	void aboutAThirdHaveCreepers() {
		int creepers = 0, rooms = 0;

		for (int x = -400; x < 400; x += 7) {
			for (int z = -400; z < 400; z += 11) {
				rooms++;

				if (Dungeons.creeper(12345L, x, (x * 31 + z) % 120 - 60, z)) {
					creepers++;
				}
			}
		}

		assertEquals(Dungeons.CREEPER_SHARE, creepers / (double) rooms, 0.03);
	}

	@Test
	void theSameRoomAlwaysAgrees() {
		for (int i = 0; i < 50; i++) {
			assertEquals(Dungeons.creeper(99L, i * 13, -20, i * 5), Dungeons.creeper(99L, i * 13, -20, i * 5));
		}
	}
}
