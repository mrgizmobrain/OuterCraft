package dev.outercraft.environment;

import org.jspecify.annotations.Nullable;

import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import net.minecraft.core.BlockPos;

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
