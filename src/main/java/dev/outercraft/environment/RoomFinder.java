package dev.outercraft.environment;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;

import org.jspecify.annotations.Nullable;

import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import dev.outercraft.universe.PlanetType.Air;

/**
 * Finding a sealed room: the air space round a cell, filled out through every cell air gets through up
 * to {@link #LIMIT}. It is sealed if walls stop the fill everywhere before then, and nothing on the way
 * leaks (a cell that cannot be known, or belongs to another face). Plants in it or in its walls (its
 * grass floor, leaves) make its air: one plant for every {@link #AIR_PER_PLANT} blocks of air makes it
 * breathable, {@link #THIN} of that thin.
 */
public final class RoomFinder {
	/** The most cells of air a sealed room may hold. */
	public static final int LIMIT = 4096;
	/** Blocks of air one plant keeps breathable. */
	public static final double AIR_PER_PLANT = 20;
	/** How much of a room's air must be made for it to be thin (as terraforming's first air). */
	public static final double THIN = 0.3;

	/** What a cell is to a room. */
	public enum Cell {
		/** Air gets through (air, plants, torches, open doors, fences, slabs...). */
		OPEN,
		OPEN_PLANT,
		/** Air does not get through (full blocks, glass, closed doors and trapdoors). */
		WALL,
		WALL_PLANT,
		/** Air may be lost through it: not loaded, outside the world, or another face's. */
		LEAK;

		boolean open() {
			return this == OPEN || this == OPEN_PLANT;
		}

		boolean plant() {
			return this == OPEN_PLANT || this == WALL_PLANT;
		}
	}

	/** What each cell is. */
	@FunctionalInterface
	public interface Cells {
		Cell at(int x, int y, int z);
	}

	/** A sealed room: its cells of air (as {@link BlockPos#asLong}), the walls round them, and the cells of its plants (in it or in its walls). */
	public record Room(LongOpenHashSet open, LongOpenHashSet walls, LongArrayList plantCells) {
		public int plants() {
			return plantCells.size();
		}

		public int volume() {
			return open.size();
		}

		/** How much of its air its plants can make: 1 for breathable. */
		public double target() {
			return RoomFinder.target(plants(), volume());
		}
	}

	private RoomFinder() {
	}

	/** The sealed room round a cell of air, or null if the cell is not air or the space round it is not sealed. */
	public static @Nullable Room find(Cells cells, int x, int y, int z) {
		return find(cells, x, y, z, LIMIT);
	}

	public static @Nullable Room find(Cells cells, int x, int y, int z, int limit) {
		Cell first = cells.at(x, y, z);

		if (!first.open()) {
			return null;
		}

		LongOpenHashSet open = new LongOpenHashSet(), walls = new LongOpenHashSet();
		LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
		long start = BlockPos.asLong(x, y, z);
		open.add(start);
		queue.enqueue(start);
		LongArrayList plants = new LongArrayList();

		if (first.plant()) {
			plants.add(start);
		}

		while (!queue.isEmpty()) {
			long at = queue.dequeueLong();
			int ax = BlockPos.getX(at), ay = BlockPos.getY(at), az = BlockPos.getZ(at);

			for (int side = 0; side < 6; side++) {
				int nx = ax + (side == 0 ? 1 : side == 1 ? -1 : 0), ny = ay + (side == 2 ? 1 : side == 3 ? -1 : 0), nz = az + (side == 4 ? 1 : side == 5 ? -1 : 0);
				long next = BlockPos.asLong(nx, ny, nz);

				if (open.contains(next) || walls.contains(next)) {
					continue;
				}

				Cell cell = cells.at(nx, ny, nz);

				if (cell == Cell.LEAK) {
					return null;
				}

				if (cell.plant()) {
					plants.add(next);
				}

				if (cell.open()) {
					if (open.size() >= limit) {
						return null;
					}

					open.add(next);
					queue.enqueue(next);
				} else {
					walls.add(next);
				}
			}
		}

		return new Room(open, walls, plants);
	}

	/** A sealed room with how much of its air is made (0 to 1), the same all through it. */
	public record Filled(Room room, double made) {
		boolean holds(long cell) {
			return room.open.contains(cell);
		}
	}

	/**
	 * What becomes of sealed rooms as the block at a place in one of them or beside one changes: the rooms sealed there now, each
	 * with the air of all it is made of spread through it. So one opened onto another shares its air with it, and one parted in two
	 * leaves each part its own. (What was in one of {@code before} and is in none of these is open to the outside now.)
	 *
	 * @param before the rooms known of with a cell at the place or beside it
	 * @param airIn how much of its air is made in a room nobody knew of, which the block had kept apart from them: the one behind
	 * the inner door of an airlock, say, as the door is opened
	 */
	public static List<Filled> changed(Cells cells, int x, int y, int z, List<Filled> before, ToDoubleFunction<Room> airIn) {
		long place = BlockPos.asLong(x, y, z);
		List<Filled> parts = new ArrayList<>(before), now = new ArrayList<>();

		if (!cells.at(x, y, z).open()) {
			// A wall now, which may have parted a room.
			for (Direction side : Direction.values()) {
				long beside = BlockPos.offset(place, side);

				if (holds(before, beside) && !holds(now, beside)) {
					addIfSealed(now, find(cells, beside), parts);
				}
			}

			return now;
		}

		Room whole = find(cells, place);

		if (whole != null && !holds(before, place)) {
			// A wall until now: whatever it kept apart from the rooms known is found as it was then. (Of a door's two halves one is told of
			// first, with the other open already, so it is not enough to take this place for a wall again.)
			Cells unknown = (cx, cy, cz) -> {
				long cell = BlockPos.asLong(cx, cy, cz);
				return cell == place || holds(before, cell) ? Cell.WALL : cells.at(cx, cy, cz);
			};

			for (Direction side : Direction.values()) {
				long beside = BlockPos.offset(place, side);
				Room found = holds(parts, beside) ? null : find(unknown, beside);

				if (found != null) {
					parts.add(new Filled(found, airIn.applyAsDouble(found)));
				}
			}
		}

		addIfSealed(now, whole, parts);
		return now;
	}

	private static boolean holds(List<Filled> rooms, long cell) {
		for (Filled room : rooms) {
			if (room.holds(cell)) {
				return true;
			}
		}

		return false;
	}

	private static @Nullable Room find(Cells cells, long cell) {
		return find(cells, BlockPos.getX(cell), BlockPos.getY(cell), BlockPos.getZ(cell));
	}

	private static void addIfSealed(List<Filled> now, @Nullable Room room, List<Filled> parts) {
		if (room == null) {
			return;
		}

		double air = 0;

		for (Filled part : parts) {
			int shared = 0;

			for (LongIterator it = part.room.open.iterator(); it.hasNext();) {
				shared += room.open.contains(it.nextLong()) ? 1 : 0;
			}

			air += part.made * shared;
		}

		now.add(new Filled(room, air / room.volume()));
	}

	/** How much of a room's air its plants can make, up to 1 (breathable). */
	public static double target(int plants, int volume) {
		return volume <= 0 ? 0 : Math.min(1, plants * AIR_PER_PLANT / volume);
	}

	/** The air in a room with this much of its air made: breathable when all of it, thin from {@link #THIN}, otherwise none of its own (null). */
	public static @Nullable Air air(double made) {
		return made >= 1 - 1e-9 ? Air.BREATHABLE : made >= THIN ? Air.THIN : null;
	}

	/**
	 * How much of its air (as {@link Room#target}, 1 for all of it) a room broken open loses each tick:
	 * all of it in a fortieth of a second for each block of air, so a room of 50 blocks empties in 1.25
	 * seconds, one of 100 in 2.5.
	 */
	public static double leakPerTick(int volume) {
		return LEAK_RATE / Math.max(1, volume);
	}

	/** Blocks of air a room broken open loses in a tick (40 a second). */
	public static final double LEAK_RATE = 2;

	/** Plants a room of this much air needs to be breathable. */
	public static int plantsNeeded(int volume) {
		return (int) Math.ceil(volume / AIR_PER_PLANT);
	}
}
