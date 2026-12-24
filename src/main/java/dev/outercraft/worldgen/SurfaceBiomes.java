package dev.outercraft.worldgen;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.level.biome.Climate;

/**
 * The game's table of biomes by climate, for the surface (depth 0), looked up by where a place's values fall among the table's
 * own bounds. The game searches a tree of thousands of boxes for the nearest one, which was a tenth of the work of making a
 * chunk, and of the far ground's (2026-12-23).
 *
 * <p>The answer is always the game's. The bounds of all its boxes cut the climates into cells; within one, the boxes round a
 * place are the same everywhere, and if they are all one biome's, that is what the game's search finds. On a bound, where boxes
 * of several biomes overlap, and outside them all (where even a cave's may be the nearest), the game is asked.
 */
final class SurfaceBiomes<T> {
	/** With more cells than this (the game's table has some 16,000; a mod's may be cut finer), the game is always asked. */
	private static final long MOST_CELLS = 1 << 20;

	private final Climate.ParameterList<T> game;
	/** The bounds of each value, in order: temperature, humidity, continentalness, erosion, weirdness. */
	private final long[][] bounds = new long[5][];
	/** Each cell's biome, those of one weirdness after another first; null where the game is to be asked. */
	private final @Nullable Object[] cells;

	SurfaceBiomes(Climate.ParameterList<T> game) {
		this.game = game;
		List<Climate.Parameter[]> boxes = new ArrayList<>();
		List<T> biomes = new ArrayList<>();

		for (var entry : game.values()) {
			Climate.ParameterPoint box = entry.getFirst();

			if (box.depth().distance(0) == 0 && box.offset() == 0) {
				boxes.add(new Climate.Parameter[] {box.temperature(), box.humidity(), box.continentalness(), box.erosion(), box.weirdness()});
				biomes.add(entry.getSecond());
			}
		}

		long count = 1;

		for (int value = 0; value < bounds.length; value++) {
			TreeSet<Long> found = new TreeSet<>();

			for (Climate.Parameter[] box : boxes) {
				found.add(box[value].min());
				found.add(box[value].max());
			}

			bounds[value] = found.stream().mapToLong(Long::longValue).toArray();
			count = Math.min(count * Math.max(0, bounds[value].length - 1), MOST_CELLS + 1);
		}

		cells = new Object[count > MOST_CELLS ? 0 : (int) count];

		if (cells.length > 0) {
			Object several = new Object();

			for (int i = 0; i < boxes.size(); i++) {
				fill(boxes.get(i), biomes.get(i), several, 0, 0);
			}

			for (int cell = 0; cell < cells.length; cell++) {
				cells[cell] = cells[cell] == several ? null : cells[cell];
			}
		}
	}

	/** Puts a biome in every cell of its box, from one value on, the cell so far being given by those before it. */
	private void fill(Climate.Parameter[] box, T biome, Object several, int value, int cell) {
		if (value == bounds.length) {
			cells[cell] = cells[cell] == null || cells[cell].equals(biome) ? biome : several;
			return;
		}

		int from = Arrays.binarySearch(bounds[value], box[value].min()), to = Arrays.binarySearch(bounds[value], box[value].max());

		for (int gap = from; gap < to; gap++) {
			fill(box, biome, several, value + 1, cell * (bounds[value].length - 1) + gap);
		}
	}

	/** The biome the game's table puts at a place of this climate on the surface. */
	T at(float temperature, float humidity, float continentalness, float erosion, float weirdness) {
		T known = known(temperature, humidity, continentalness, erosion, weirdness);
		return known != null ? known : game.findValue(Climate.target(temperature, humidity, continentalness, erosion, 0, weirdness));
	}

	/** {@link #at}, or null where the game is to be asked. */
	@SuppressWarnings("unchecked")
	@Nullable T known(float temperature, float humidity, float continentalness, float erosion, float weirdness) {
		if (cells.length == 0) {
			return null;
		}

		int t = gap(bounds[0], temperature), h = gap(bounds[1], humidity), c = gap(bounds[2], continentalness), e = gap(bounds[3], erosion), w = gap(bounds[4], weirdness);

		if ((t | h | c | e | w) < 0) {
			return null;
		}

		return (T) cells[(((t * (bounds[1].length - 1) + h) * (bounds[2].length - 1) + c) * (bounds[3].length - 1) + e) * (bounds[4].length - 1) + w];
	}

	/** Which gap between a value's bounds it falls in, from 0 on; -1 if it is on a bound, or outside them all. */
	private static int gap(long[] bounds, float value) {
		long exact = Climate.quantizeCoord(value);
		int above = 0;

		while (above < bounds.length && bounds[above] < exact) {
			above++;
		}

		return above == 0 || above == bounds.length || bounds[above] == exact ? -1 : above - 1;
	}
}
