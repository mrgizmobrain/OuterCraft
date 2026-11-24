package dev.outercraft.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.minecraft.core.BlockPos;

import dev.outercraft.environment.RoomFinder.Cell;
import dev.outercraft.universe.PlanetType.Air;

class RoomFinderTest {
	/** A world of open air with what is set in it. */
	private static final class Grid implements RoomFinder.Cells {
		final Map<Long, Cell> set = new HashMap<>();

		@Override
		public Cell at(int x, int y, int z) {
			return set.getOrDefault(BlockPos.asLong(x, y, z), Cell.OPEN);
		}

		void put(int x, int y, int z, Cell cell) {
			set.put(BlockPos.asLong(x, y, z), cell);
		}

		/** A hollow box of walls, its inside from 0, 0, 0 to w - 1, h - 1, d - 1. */
		Grid box(int w, int h, int d) {
			for (int x = -1; x <= w; x++) {
				for (int y = -1; y <= h; y++) {
					for (int z = -1; z <= d; z++) {
						boolean inside = x >= 0 && x < w && y >= 0 && y < h && z >= 0 && z < d;

						if (!inside) {
							put(x, y, z, Cell.WALL);
						}
					}
				}
			}

			return this;
		}
	}

	@Test
	void aClosedBoxIsARoom() {
		RoomFinder.Room room = RoomFinder.find(new Grid().box(5, 3, 5), 2, 1, 2);
		assertNotNull(room);
		assertEquals(75, room.volume());
		assertEquals(0, room.plants());
		// Its walls, not counting the box's edges and corners, which no cell of air touches.
		assertEquals(2 * (5 * 5) + 2 * (5 * 3) + 2 * (5 * 3), room.walls().size());
		assertEquals(4, RoomFinder.plantsNeeded(75));
	}

	@Test
	void aHoleLetsTheAirOut() {
		Grid grid = new Grid().box(5, 3, 5);
		grid.put(5, 1, 2, Cell.OPEN);
		assertNull(RoomFinder.find(grid, 2, 1, 2));
	}

	@Test
	void aLeakIsNotARoom() {
		Grid grid = new Grid().box(5, 3, 5);
		grid.put(2, 3, 2, Cell.LEAK);
		assertNull(RoomFinder.find(grid, 2, 1, 2));
	}

	@Test
	void tooBigIsNotARoom() {
		assertNotNull(RoomFinder.find(new Grid().box(16, 16, 16), 1, 1, 1));
		assertNull(RoomFinder.find(new Grid().box(17, 16, 16), 1, 1, 1));
		assertNull(RoomFinder.find(new Grid(), 0, 0, 0));
	}

	@Test
	void notFromInsideAWall() {
		assertNull(RoomFinder.find(new Grid().box(5, 3, 5), 5, 1, 1));
	}

	@Test
	void plantsInItAndInItsWallsCount() {
		Grid grid = new Grid().box(5, 3, 5);
		// A grass floor block, a flower on it, and leaves in a wall (each counted once).
		grid.put(1, -1, 1, Cell.WALL_PLANT);
		grid.put(1, 0, 1, Cell.OPEN_PLANT);
		grid.put(-1, 1, 3, Cell.WALL_PLANT);
		RoomFinder.Room room = RoomFinder.find(grid, 2, 1, 2);
		assertNotNull(room);
		assertEquals(3, room.plants());
		assertEquals(3 * RoomFinder.AIR_PER_PLANT / 75, room.target(), 1e-9);
		grid.put(3, 0, 3, Cell.OPEN_PLANT);
		assertEquals(1, RoomFinder.find(grid, 2, 1, 2).target(), 1e-9);
	}

	@Test
	void airByHowMuchIsMade() {
		assertNull(RoomFinder.air(0));
		assertNull(RoomFinder.air(0.29));
		assertEquals(Air.THIN, RoomFinder.air(0.3));
		assertEquals(Air.THIN, RoomFinder.air(0.99));
		assertEquals(Air.BREATHABLE, RoomFinder.air(1));
		assertEquals(0, RoomFinder.target(0, 0));
		assertEquals(1, RoomFinder.target(100, 20));
	}

	@Test
	void airLeaksOutByTheRoomsSize() {
		// A full room of 50 blocks empties in 1.25 seconds (25 ticks), one of 100 in 2.5 (50 ticks).
		assertEquals(25, 1 / RoomFinder.leakPerTick(50), 1e-9);
		assertEquals(50, 1 / RoomFinder.leakPerTick(100), 1e-9);
	}

	@Test
	void aRoomNeverWorseThanOutside() {
		assertEquals(Air.BREATHABLE, LocalAir.better(Air.NONE, Air.BREATHABLE));
		assertEquals(Air.THIN, LocalAir.better(Air.NONE, Air.THIN));
		assertEquals(Air.THIN, LocalAir.better(Air.TOXIC, Air.THIN));
		assertEquals(Air.BREATHABLE, LocalAir.better(Air.THIN, Air.BREATHABLE));
		assertEquals(Air.THIN, LocalAir.better(Air.THIN, null));
		assertEquals(Air.BREATHABLE, LocalAir.better(Air.BREATHABLE, Air.THIN));
		assertEquals(Air.NONE, LocalAir.better(Air.NONE, null));
	}
}
