package dev.outercraft.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import net.minecraft.core.BlockPos;

import dev.outercraft.environment.RoomFinder.Cell;
import dev.outercraft.environment.RoomFinder.Filled;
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

	/** An airlock's chamber, 2 by 3 by 5, against a room of 5 by 3 by 5 with plants for all its air, a wall with a door at 5, 1, 2 between them. */
	private static Grid airlock() {
		Grid grid = new Grid().box(5, 3, 5);

		for (int x = 5; x <= 8; x++) {
			for (int y = -1; y <= 3; y++) {
				for (int z = -1; z <= 5; z++) {
					boolean inside = x >= 6 && x < 8 && y >= 0 && y < 3 && z >= 0 && z < 5;
					grid.put(x, y, z, inside ? Cell.OPEN : Cell.WALL);
				}
			}
		}

		for (int z = 0; z < 4; z++) {
			grid.put(0, 0, z, Cell.OPEN_PLANT);
		}

		return grid;
	}

	private static Filled room(Grid grid, int x, int y, int z, double made) {
		RoomFinder.Room room = RoomFinder.find(grid, x, y, z);
		assertNotNull(room);
		return new Filled(room, made);
	}

	@Test
	void anAirlockOpenedToARoomNobodyHadBeenInHasThatRoomsAir() {
		Grid grid = airlock();
		Filled chamber = room(grid, 6, 1, 2, 0);
		assertEquals(30, chamber.room().volume());
		grid.put(5, 1, 2, Cell.OPEN);
		// (Until 2026-12-26 the joined room had only the chamber's: none.)
		List<Filled> joined = RoomFinder.changed(grid, 5, 1, 2, List.of(chamber), RoomFinder.Room::target);
		assertEquals(1, joined.size());
		assertEquals(75 + 1 + 30, joined.getFirst().room().volume());
		assertEquals(75 / 106.0, joined.getFirst().made(), 1e-9);
		// One whose walls were just set has none yet.
		assertEquals(0, RoomFinder.changed(grid, 5, 1, 2, List.of(chamber), unknown -> {
			assertEquals(75, unknown.volume());
			assertTrue(unknown.walls().contains(BlockPos.asLong(5, 1, 2)));
			return 0;
		}).getFirst().made());
	}

	/** The game tells of a door's upper half first, with the lower open already. */
	@Test
	void aDoorsHalvesAreToldOfOneAfterTheOther() {
		Grid grid = airlock();
		Filled chamber = room(grid, 6, 1, 2, 0);
		grid.put(5, 0, 2, Cell.OPEN);
		grid.put(5, 1, 2, Cell.OPEN);
		List<Filled> upper = RoomFinder.changed(grid, 5, 1, 2, List.of(chamber), unknown -> {
			assertEquals(75 + 1, unknown.volume(), "the room behind with the lower half, without the chamber");
			// (The door that whoever is in the chamber has just shut behind them: as a wall of that room it would mean that this is a new one.)
			assertFalse(unknown.walls().contains(BlockPos.asLong(8, 1, 2)));
			return unknown.target();
		});
		List<Filled> lower = RoomFinder.changed(grid, 5, 0, 2, upper, unknown -> fail("it was all known"));

		for (List<Filled> joined : List.of(upper, lower)) {
			assertEquals(1, joined.size());
			assertEquals(75 + 2 + 30, joined.getFirst().room().volume());
			assertEquals(76 / 107.0, joined.getFirst().made(), 1e-9);
		}
	}

	@Test
	void roomsOpenedOntoEachOtherShareTheirAir() {
		Grid grid = airlock();
		Filled hub = room(grid, 2, 1, 2, 1), chamber = room(grid, 6, 1, 2, 0.5);
		grid.put(5, 1, 2, Cell.OPEN);

		for (List<Filled> known : List.of(List.of(hub, chamber), List.of(chamber, hub))) {
			List<Filled> joined = RoomFinder.changed(grid, 5, 1, 2, known, unknown -> fail("both were known"));
			assertEquals(1, joined.size());
			assertEquals((75 + 0.5 * 30) / 106, joined.getFirst().made(), 1e-9);
		}
	}

	@Test
	void aRoomPartedLeavesEachPartItsAir() {
		Grid grid = airlock();
		grid.put(5, 1, 2, Cell.OPEN);
		Filled joined = room(grid, 2, 1, 2, 0.8);
		grid.put(5, 1, 2, Cell.WALL);
		List<Filled> parts = RoomFinder.changed(grid, 5, 1, 2, List.of(joined), unknown -> fail("it was all known"));
		assertEquals(Set.of(75, 30), parts.stream().map(part -> part.room().volume()).collect(Collectors.toSet()));
		parts.forEach(part -> assertEquals(0.8, part.made(), 1e-9));

		// With the chamber open to the outside, only the room behind the door is sealed.
		grid.put(8, 1, 2, Cell.OPEN);
		List<Filled> left = RoomFinder.changed(grid, 5, 1, 2, List.of(joined), unknown -> fail("it was all known"));
		assertEquals(List.of(75), left.stream().map(part -> part.room().volume()).toList());
	}

	@Test
	void aRoomBrokenOpenIsNoneAnyMore() {
		Grid grid = airlock();
		Filled chamber = room(grid, 6, 1, 2, 0);
		grid.put(8, 1, 2, Cell.OPEN);
		assertEquals(List.of(), RoomFinder.changed(grid, 8, 1, 2, List.of(chamber), unknown -> fail("the outside is no room")));
	}

	@Test
	void aBlockSetInARoomOrDugFromItsWallsChangesItsAirByThatMuch() {
		Grid grid = new Grid().box(5, 3, 5);
		Filled room = room(grid, 2, 1, 2, 0.5);
		grid.put(2, 0, 2, Cell.WALL);
		Filled smaller = RoomFinder.changed(grid, 2, 0, 2, List.of(room), unknown -> fail("it was all known")).getFirst();
		assertEquals(74, smaller.room().volume());
		assertEquals(0.5, smaller.made(), 1e-9);

		// Dug two deep into a wall, with rock behind it.
		grid.put(5, 1, 2, Cell.OPEN);

		for (int[] rock : new int[][] {{6, 1, 2}, {5, 0, 2}, {5, 2, 2}, {5, 1, 1}, {5, 1, 3}}) {
			grid.put(rock[0], rock[1], rock[2], Cell.WALL);
		}

		Filled bigger = RoomFinder.changed(grid, 5, 1, 2, List.of(smaller), unknown -> fail("there is only rock")).getFirst();
		assertEquals(75, bigger.room().volume());
		assertEquals(0.5 * 74 / 75, bigger.made(), 1e-9);

		// A plant set in it changes its plants, not its air.
		grid.put(1, 0, 1, Cell.OPEN_PLANT);
		Filled planted = RoomFinder.changed(grid, 1, 0, 1, List.of(bigger), unknown -> fail("it was all known")).getFirst();
		assertEquals(1, planted.room().plants());
		assertEquals(bigger.made(), planted.made(), 1e-9);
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
