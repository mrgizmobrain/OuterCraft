package dev.outercraft.lod;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BambooLeaves;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

import dev.outercraft.math.CubeFace;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.PlanetUnderground;

/**
 * Trees for the far ground, from the seed alone: of the kinds the game's decoration grows in each biome, about as many, and shaped
 * as it shapes them, but not where it grows them (that takes running the decoration itself on the real chunk). Each cell of a grid
 * of {@link #GRID} blocks has a few chances of a tree, at places hashed from the body's seed. A tree stands on the ground at its own
 * trunk, by the biome there, so its crown is level whatever the ground under it does, and woods end as raggedly as real ones.
 *
 * <p>(Until 2026-12-23 each column had the crown its own biome and ground would give it: woods were solid blocks that ended in
 * straight lines, their crowns in steps down every slope, spruces as flat as oaks, and plains had ten times their trees.)
 */
final class FarTrees {
	/** Each cell of this many blocks a side has a few chances of a tree. */
	static final int GRID = 4;
	/** The widest crown, in blocks from its trunk. */
	static final int REACH = 7;
	/** How many crowns of different shapes a kind has for each height. */
	private static final int VARIANTS = 6;

	/** Lays the rows of a crown on a trunk this high (its highest leaves first), as the game's foliage placers do. */
	private interface Crown {
		void lay(Rows rows, int trunk, int variant);
	}

	/** The columns of a crown as its rows are laid, one under another. */
	private static final class Rows {
		private static final int SIDE = 2 * REACH + 2;
		private final boolean wide;
		private final int[] low = new int[SIDE * SIDE], high = new int[SIDE * SIDE];
		private final boolean[] there = new boolean[SIDE * SIDE], sure = new boolean[SIDE * SIDE];

		/** @param wide whether the trunk is two blocks wide each way (from its spot on) */
		Rows(boolean wide) {
			this.wide = wide;
		}

		/** A square row reaching this far from the trunk, its corners left off, or there half the time. */
		void square(int y, int radius, boolean corners) {
			for (int x = -radius; x <= radius + (wide ? 1 : 0); x++) {
				for (int z = -radius; z <= radius + (wide ? 1 : 0); z++) {
					boolean corner = radius > 0 && from(x) == radius && from(z) == radius;

					if (!corner || corners) {
						add(x, z, y, !corner);
					}
				}
			}
		}

		/** A round row. */
		void round(int y, double radius) {
			int most = (int) radius;

			for (int x = -most; x <= most + (wide ? 1 : 0); x++) {
				for (int z = -most; z <= most + (wide ? 1 : 0); z++) {
					if (from(x) * from(x) + from(z) * from(z) <= radius * radius) {
						add(x, z, y, true);
					}
				}
			}
		}

		/** How far a column is from the trunk along an axis. */
		private int from(int x) {
			return wide && x > 0 ? x - 1 : Math.abs(x);
		}

		private void add(int x, int z, int y, boolean surely) {
			int at = (x + REACH) * SIDE + z + REACH;

			// (The lowest rows of a big cone on a short trunk are in the ground.)
			if (y < 0) {
				return;
			}

			if (!there[at] || surely && !sure[at]) {
				there[at] = true;
				sure[at] = surely;
				high[at] = y + 1;
				low[at] = y;
			} else if (surely && low[at] - y <= 2) {
				// (A gap of one block is still the crown, as RealGround has it.)
				low[at] = y;
			}
		}

		Shape shape() {
			int count = 0;

			for (boolean one : there) {
				count += one ? 1 : 0;
			}

			byte[] xs = new byte[count], zs = new byte[count], lows = new byte[count], highs = new byte[count];
			boolean[] maybe = new boolean[count];
			double area = 0, lowest = 0, highest = 0;
			int n = 0;

			for (int at = 0; at < there.length; at++) {
				if (there[at]) {
					double share = sure[at] ? 1 : 0.5;
					xs[n] = (byte) (at / SIDE - REACH);
					zs[n] = (byte) (at % SIDE - REACH);
					lows[n] = (byte) low[at];
					highs[n] = (byte) high[at];
					maybe[n++] = !sure[at];
					area += share;
					lowest += share * low[at];
					highest += share * high[at];
				}
			}

			return new Shape(xs, zs, lows, highs, maybe, area, lowest / area, highest / area);
		}
	}

	/**
	 * A crown seen from above: the columns round its trunk it is over, how low and high its leaves reach there in blocks over the
	 * tree's foot (the second not included), and whether they are there only half the time; how many columns that is, and how low
	 * and high they reach on average.
	 */
	private record Shape(byte[] x, byte[] z, byte[] low, byte[] high, boolean[] maybe, double area, double middleLow, double middleHigh) {
	}

	/** Kinds of tree, with the trunks and crowns the game gives them. */
	enum Kind {
		OAK(() -> Blocks.OAK_LOG, () -> Blocks.OAK_LEAVES, 4, 3, false, blob(2)),
		/** The game's big oaks: a few balls of leaves on branches, here one bigger one. */
		FANCY_OAK(() -> Blocks.OAK_LOG, () -> Blocks.OAK_LEAVES, 6, 6, false, (rows, h, v) -> {
			rows.round(h + 1, 2.3);
			rows.round(h, 3.2);
			rows.round(h - 1, 3.7);
			rows.round(h - 2, 3.7);
			rows.round(h - 3, 3.2);
		}),
		SWAMP_OAK(() -> Blocks.OAK_LOG, () -> Blocks.OAK_LEAVES, 5, 4, false, blob(3)),
		BIRCH(() -> Blocks.BIRCH_LOG, () -> Blocks.BIRCH_LEAVES, 5, 3, false, blob(2)),
		TALL_BIRCH(() -> Blocks.BIRCH_LOG, () -> Blocks.BIRCH_LEAVES, 7, 7, false, blob(2)),
		/** Cones in steps: rows of leaves growing out from the tip down, and drawn in again, three times over. */
		SPRUCE(() -> Blocks.SPRUCE_LOG, () -> Blocks.SPRUCE_LEAVES, 5, 4, false, (rows, h, v) -> {
			int widest = 2 + v / 3, reach = v & 1, most = 1, least = 0;

			for (int y = v % 3; y >= -Math.max(4, h - 1 - (v & 1)); y--) {
				rows.square(h + y, reach, false);

				if (reach >= most) {
					reach = least;
					least = 1;
					most = Math.min(most + 1, widest);
				} else {
					reach++;
				}
			}
		}),
		/** A small crown on a tall bare trunk. */
		PINE(() -> Blocks.SPRUCE_LOG, () -> Blocks.SPRUCE_LEAVES, 6, 5, false, (rows, h, v) -> {
			int deep = 3 + (v & 1), widest = 1 + v % 3, reach = 0;

			for (int y = 1; y >= 1 - deep; y--) {
				rows.square(h + y, reach, false);
				reach += reach >= 1 && y == 2 - deep ? -1 : reach < widest ? 1 : 0;
			}
		}),
		MEGA_SPRUCE(() -> Blocks.SPRUCE_LOG, () -> Blocks.SPRUCE_LEAVES, 14, 15, true, mega(13, 5)),
		MEGA_PINE(() -> Blocks.SPRUCE_LOG, () -> Blocks.SPRUCE_LEAVES, 14, 15, true, mega(3, 5)),
		JUNGLE(() -> Blocks.JUNGLE_LOG, () -> Blocks.JUNGLE_LEAVES, 4, 9, false, blob(2)),
		MEGA_JUNGLE(() -> Blocks.JUNGLE_LOG, () -> Blocks.JUNGLE_LEAVES, 12, 18, true, (rows, h, v) -> {
			rows.round(h, 3);
			rows.round(h - 1, 4);
			rows.round(h - 2, 5);
		}),
		JUNGLE_BUSH(() -> Blocks.JUNGLE_LOG, () -> Blocks.OAK_LEAVES, 1, 1, false, (rows, h, v) -> {
			rows.square(h + 1, 0, false);
			rows.square(h, 1, true);
			rows.square(h - 1, 2, true);
		}),
		ACACIA(() -> Blocks.ACACIA_LOG, () -> Blocks.ACACIA_LEAVES, 5, 5, false, (rows, h, v) -> {
			rows.round(h, 2);
			rows.square(h - 1, 3, false);
		}),
		DARK_OAK(() -> Blocks.DARK_OAK_LOG, () -> Blocks.DARK_OAK_LEAVES, 6, 4, true, darkOak()),
		PALE_OAK(() -> Blocks.PALE_OAK_LOG, () -> Blocks.PALE_OAK_LEAVES, 6, 4, true, darkOak()),
		CHERRY(() -> Blocks.CHERRY_LOG, () -> Blocks.CHERRY_LEAVES, 7, 2, false, (rows, h, v) -> {
			// (On one to three branches: the more, the wider.)
			double wide = 4.3 + 0.7 * (v % 3);
			rows.round(h + 2, wide - 2);
			rows.round(h + 1, wide - 0.8);
			rows.round(h, wide);
			rows.round(h - 1, wide);
			rows.round(h - 2, wide - 1);
		}),
		RED_POPLAR(() -> Blocks.POPLAR_LOG, () -> Blocks.RED_POPLAR_LEAVES, 7, 5, false, poplar()),
		ORANGE_POPLAR(() -> Blocks.POPLAR_LOG, () -> Blocks.ORANGE_POPLAR_LEAVES, 7, 5, false, poplar()),
		YELLOW_POPLAR(() -> Blocks.POPLAR_LOG, () -> Blocks.YELLOW_POPLAR_LEAVES, 7, 5, false, poplar()),
		MANGROVE(() -> Blocks.MANGROVE_LOG, () -> Blocks.MANGROVE_LEAVES, 6, 5, false, (rows, h, v) -> {
			rows.round(h + 1, 2);
			rows.round(h, 3.2);
			rows.round(h - 1, 3.2);
		}),
		/** Phase 8f: a fungal world's huge fungi and giant mushrooms (their hats and caps as the crown). */
		CRIMSON(() -> Blocks.CRIMSON_STEM, () -> Blocks.NETHER_WART_BLOCK, 5, 8, false, fungus()),
		WARPED(() -> Blocks.WARPED_STEM, () -> Blocks.WARPED_WART_BLOCK, 5, 8, false, fungus()),
		RED_MUSHROOM(() -> Blocks.MUSHROOM_STEM, () -> Blocks.RED_MUSHROOM_BLOCK, 4, 3, false, (rows, h, v) -> {
			rows.square(h, 1, true);
			rows.square(h - 1, 2, false);
			rows.square(h - 2, 2, false);
			rows.square(h - 3, 2, false);
		}),
		BROWN_MUSHROOM(() -> Blocks.MUSHROOM_STEM, () -> Blocks.BROWN_MUSHROOM_BLOCK, 4, 3, false, (rows, h, v) -> rows.square(h, 3, false)),
		/** Not a tree, but as high as one: a stalk of leaves from the ground up (see {@link Canopy#bamboo}). */
		BAMBOO(() -> Blocks.BAMBOO, () -> Blocks.BAMBOO, 5, 12, false, (rows, h, v) -> {
			for (int y = h - 1; y >= 0; y--) {
				rows.square(y, 0, false);
			}
		});

		final Supplier<Block> log, leaves;
		/** The lowest trunk, in blocks, and how many heights there are from it up. */
		private final int least, heights;
		private final boolean wide;
		/** Its crowns, by the trunk's height and variant. */
		private final Shape[][] shapes;
		/** How many columns its crowns are over, and how low and high they reach there, on average. */
		final double area, middleLow, middleHigh;

		Kind(Supplier<Block> log, Supplier<Block> leaves, int least, int heights, boolean wide, Crown crown) {
			this.log = log;
			this.leaves = leaves;
			this.least = least;
			this.heights = heights;
			this.wide = wide;
			this.shapes = new Shape[heights][VARIANTS];
			double area = 0, low = 0, high = 0;

			for (int h = 0; h < heights; h++) {
				for (int v = 0; v < VARIANTS; v++) {
					Rows rows = new Rows(wide);
					crown.lay(rows, least + h, v);
					Shape shape = shapes[h][v] = rows.shape();
					area += shape.area();
					low += shape.area() * shape.middleLow();
					high += shape.area() * shape.middleHigh();
				}
			}

			this.area = area / (heights * VARIANTS);
			this.middleLow = low / area;
			this.middleHigh = high / area;
		}

		/** Its leaves as they are drawn (a stalk of bamboo's, the big ones). */
		BlockState leaves() {
			BlockState state = leaves.get().defaultBlockState();
			return state.hasProperty(BlockStateProperties.BAMBOO_LEAVES) ? state.setValue(BlockStateProperties.BAMBOO_LEAVES, BambooLeaves.LARGE) : state;
		}

		static final Kind[] ALL = values();
	}

	/** The game's usual crown: two narrow rows over two wide ones. */
	private static Crown blob(int radius) {
		return (rows, h, v) -> {
			rows.square(h, radius - 1, false);
			rows.square(h - 1, radius - 1, true);
			rows.square(h - 2, radius, true);
			rows.square(h - 3, radius, true);
		};
	}

	/** The giant spruces' and pines' cones, this deep at least and so many more. */
	private static Crown mega(int least, int more) {
		return (rows, h, v) -> {
			int deep = least + v * more / VARIANTS;

			for (int down = 0; down <= deep; down++) {
				rows.round(h - down, Math.floor(down * 3.5 / deep) + (down % 4 == 3 ? 1 : 0));
			}
		};
	}

	private static Crown darkOak() {
		return (rows, h, v) -> {
			if ((v & 1) == 0) {
				rows.square(h + 2, 0, false);
			}

			rows.round(h + 1, 2);
			rows.square(h, 3, false);
			rows.square(h - 1, 2, true);
		};
	}

	private static Crown poplar() {
		return (rows, h, v) -> {
			double wide = 4.2 + 0.4 * (v % 3);
			rows.round(h + 1, wide - 1.8);
			rows.round(h, wide - 0.6);

			for (int down = 1; down <= 4; down++) {
				rows.round(h - down, wide);
			}

			rows.round(h - 5, wide - 1.5);
		};
	}

	private static Crown fungus() {
		return (rows, h, v) -> {
			rows.square(h, 1, true);

			for (int down = 1; down <= 4 + v % 3; down++) {
				rows.square(h - down, down > 3 && v > 3 ? 3 : 2, true);
			}
		};
	}

	/** What grows in a biome: how many trees a chunk on average, and of which kinds in what shares. */
	private static final class Planting {
		final double perCell;
		final Kind[] kinds;
		/** For each kind, its share of the trees and of those before it. */
		final double[] upTo;
		/** For each kind, its share of the ground that is under crowns, and of those before it. */
		final double[] coverUpTo;
		/** How much of the ground is under crowns. */
		final double cover;

		Planting(double perChunk, Object... kindsAndShares) {
			int n = kindsAndShares.length / 2;
			perCell = perChunk * GRID * GRID / 256;
			kinds = new Kind[n];
			upTo = new double[n];
			coverUpTo = new double[n];
			double shares = 0, areas = 0;

			for (int k = 0; k < n; k++) {
				kinds[k] = (Kind) kindsAndShares[2 * k];
				double share = ((Number) kindsAndShares[2 * k + 1]).doubleValue();
				upTo[k] = shares += share;
				coverUpTo[k] = areas += share * kinds[k].area;
			}

			for (int k = 0; k < n; k++) {
				upTo[k] /= shares;
				coverUpTo[k] /= areas;
			}

			// Thrown down at random, crowns lie over one another too.
			cover = 1 - Math.exp(-perChunk / 256 * areas / shares);
		}

		private static Kind pick(Kind[] kinds, double[] upTo, double roll) {
			for (int k = 0; k < kinds.length - 1; k++) {
				if (roll < upTo[k]) {
					return kinds[k];
				}
			}

			return kinds[kinds.length - 1];
		}
	}

	/** As the game's own features plant them (its placed features' counts, less the trees of thick woods that find no room). */
	private static final Map<PlanetBiome, Planting> PLANTINGS = new EnumMap<>(PlanetBiome.class);

	static {
		Planting plains = new Planting(0.05, Kind.OAK, 2, Kind.FANCY_OAK, 1), taiga = new Planting(9.5, Kind.SPRUCE, 2, Kind.PINE, 1);
		PLANTINGS.put(PlanetBiome.PLAINS, plains);
		PLANTINGS.put(PlanetBiome.SUNFLOWER_PLAINS, plains);
		PLANTINGS.put(PlanetBiome.FOREST, new Planting(9.5, Kind.OAK, 7, Kind.BIRCH, 2, Kind.FANCY_OAK, 1));
		PLANTINGS.put(PlanetBiome.FLOWER_FOREST, new Planting(6, Kind.OAK, 7, Kind.BIRCH, 2, Kind.FANCY_OAK, 1));
		PLANTINGS.put(PlanetBiome.BIRCH_FOREST, new Planting(9.5, Kind.BIRCH, 1));
		PLANTINGS.put(PlanetBiome.OLD_GROWTH_BIRCH_FOREST, new Planting(9.5, Kind.BIRCH, 1, Kind.TALL_BIRCH, 1));
		PLANTINGS.put(PlanetBiome.DARK_FOREST, new Planting(13, Kind.DARK_OAK, 67, Kind.BIRCH, 14, Kind.OAK, 6, Kind.FANCY_OAK, 6, Kind.RED_MUSHROOM, 5, Kind.BROWN_MUSHROOM, 2));
		PLANTINGS.put(PlanetBiome.TAIGA, taiga);
		PLANTINGS.put(PlanetBiome.SNOWY_TAIGA, taiga);
		PLANTINGS.put(PlanetBiome.GROVE, taiga);
		PLANTINGS.put(PlanetBiome.OLD_GROWTH_SPRUCE_TAIGA, new Planting(9, Kind.MEGA_SPRUCE, 1, Kind.PINE, 1, Kind.SPRUCE, 1));
		PLANTINGS.put(PlanetBiome.OLD_GROWTH_PINE_TAIGA, new Planting(9, Kind.MEGA_PINE, 31, Kind.PINE, 33, Kind.SPRUCE, 33, Kind.MEGA_SPRUCE, 3));
		PLANTINGS.put(PlanetBiome.SNOWY_PLAINS, new Planting(0.1, Kind.SPRUCE, 1));
		PLANTINGS.put(PlanetBiome.ICE_SPIKES, new Planting(0.1, Kind.SPRUCE, 1));
		PLANTINGS.put(PlanetBiome.MEADOW, new Planting(0.01, Kind.FANCY_OAK, 1, Kind.TALL_BIRCH, 1));
		PLANTINGS.put(PlanetBiome.WINDSWEPT_HILLS, new Planting(0.1, Kind.SPRUCE, 7, Kind.OAK, 2, Kind.FANCY_OAK, 1));
		PLANTINGS.put(PlanetBiome.WINDSWEPT_GRAVELLY_HILLS, new Planting(0.1, Kind.SPRUCE, 7, Kind.OAK, 2, Kind.FANCY_OAK, 1));
		PLANTINGS.put(PlanetBiome.WINDSWEPT_FOREST, new Planting(3.1, Kind.SPRUCE, 7, Kind.OAK, 2, Kind.FANCY_OAK, 1));
		PLANTINGS.put(PlanetBiome.SAVANNA, new Planting(1.1, Kind.ACACIA, 4, Kind.OAK, 1));
		PLANTINGS.put(PlanetBiome.SAVANNA_PLATEAU, new Planting(1.1, Kind.ACACIA, 4, Kind.OAK, 1));
		PLANTINGS.put(PlanetBiome.WINDSWEPT_SAVANNA, new Planting(2.1, Kind.ACACIA, 4, Kind.OAK, 1));
		PLANTINGS.put(PlanetBiome.JUNGLE, new Planting(34, Kind.JUNGLE_BUSH, 45, Kind.JUNGLE, 28, Kind.MEGA_JUNGLE, 15, Kind.FANCY_OAK, 10));
		PLANTINGS.put(PlanetBiome.SPARSE_JUNGLE, new Planting(2.1, Kind.JUNGLE_BUSH, 45, Kind.JUNGLE, 45, Kind.FANCY_OAK, 10));
		// (Where there is no bamboo: see Canopy#grow.)
		PLANTINGS.put(PlanetBiome.BAMBOO_JUNGLE, new Planting(14, Kind.MEGA_JUNGLE, 65, Kind.JUNGLE_BUSH, 27, Kind.FANCY_OAK, 8));
		PLANTINGS.put(PlanetBiome.SWAMP, new Planting(2.1, Kind.SWAMP_OAK, 1));
		PLANTINGS.put(PlanetBiome.MANGROVE_SWAMP, new Planting(16, Kind.MANGROVE, 1));
		PLANTINGS.put(PlanetBiome.WOODED_BADLANDS, new Planting(5.1, Kind.OAK, 1));
		PLANTINGS.put(PlanetBiome.PALE_GARDEN, new Planting(12, Kind.PALE_OAK, 1));
		PLANTINGS.put(PlanetBiome.CHERRY_GROVE, new Planting(8, Kind.CHERRY, 1));
		PLANTINGS.put(PlanetBiome.DAPPLED_FOREST, new Planting(4.5, Kind.RED_POPLAR, 200, Kind.ORANGE_POPLAR, 240, Kind.YELLOW_POPLAR, 90, Kind.SPRUCE, 27));
		PLANTINGS.put(PlanetBiome.MUSHROOM_FIELDS, new Planting(1, Kind.RED_MUSHROOM, 1, Kind.BROWN_MUSHROOM, 1));
		PLANTINGS.put(PlanetBiome.FUNGAL_FOREST, new Planting(9, Kind.CRIMSON, 5, Kind.WARPED, 4));
	}

	/** The most trees a cell has in any biome. */
	private static final double MOST_PER_CELL = PLANTINGS.values().stream().mapToDouble(planting -> planting.perCell).max().orElse(0);

	private FarTrees() {
	}

	/** How much of a biome's ground is under trees' crowns, 0 to 1. */
	static double cover(PlanetBiome biome) {
		Planting planting = PLANTINGS.get(biome);
		return planting == null ? 0 : planting.cover;
	}

	/** One of the kinds over a biome's ground, by a roll from 0 to 1: the more of the ground is under a kind's crowns, the likelier it is. */
	static Kind over(PlanetBiome biome, double roll) {
		Planting planting = PLANTINGS.get(biome);
		return Planting.pick(planting.kinds, planting.coverUpTo, roll);
	}

	/**
	 * How much of a chunk's ground has bamboo on it in a bamboo jungle, 0 to 1: by the same noise as the game's own feature plants it by,
	 * at the same place of the map, so that far bamboo stands where the real chunks have it.
	 */
	@SuppressWarnings("deprecation")
	static double bamboo(int mapX, int mapZ) {
		double stalks = Math.ceil((Biome.BIOME_INFO_NOISE.get((mapX & ~15) / 80.0, (mapZ & ~15) / 80.0) + 0.3) * 160);
		return stalks <= 0 ? 0 : 1 - Math.exp(-stalks / 256);
	}

	/** How likely a tree finds room among bamboo that takes this much of the ground: none may stand where its trunk needs air round it. */
	static double room(Kind kind, double bamboo) {
		return Math.pow(1 - bamboo, kind.wide ? 18 : kind == Kind.JUNGLE_BUSH ? 1 : 9);
	}

	/** What trees stand on, on one face's map. */
	interface Land {
		/** The top of the seas, in blocks over the body's middle; {@link Integer#MIN_VALUE} for none. */
		int seaTop();

		/** The top of the ground in a column (a sea's floor), likewise; {@link PlanetTerrain#NO_GROUND} where nothing by the seed could grow (no soil, or a place the server has told of). */
		int footAt(int lx, int lz);

		/** The biome over the ground there. */
		@Nullable PlanetBiome biomeAt(int lx, int lz, int foot);

		/** Whether it is a crag's bare rock. */
		boolean steepAt(int lx, int lz, int foot);

		/** Whether snow lies there, this high over the body's middle. */
		boolean snowsAt(PlanetBiome biome, int lx, int ly, int lz);

		/** How much of the ground there bamboo stands on, if it is a bamboo jungle ({@link FarTrees#bamboo}). */
		double bambooAt(int lx, int lz);
	}

	/** Swamps' trees stand in water up to this deep. */
	private static final int WADING = 2;

	/** The trees over a square of a face's map, seen from above, block column by block column ({@code (x - x0) * side + z - z0}). */
	static final class Canopy {
		/** Where the leaves over a column begin and end (this not included), in blocks over the body's middle; the end is 0 for none. */
		int[] low = {}, high = {};
		/** Of which kind they are ({@link Kind#ALL}), and the trunk standing in a column (one more than its kind's place; 0 for none). */
		byte[] kind = {}, trunk = {};
		/** Whether snow lies on them. */
		boolean[] snowy = {};
		private int x0, z0, side;

		private void begin(int x0, int z0, int side) {
			this.x0 = x0;
			this.z0 = z0;
			this.side = side;
			int size = side * side;

			if (high.length < size) {
				low = new int[size];
				high = new int[size];
				kind = new byte[size];
				trunk = new byte[size];
				snowy = new boolean[size];
			} else {
				Arrays.fill(high, 0, size, 0);
				Arrays.fill(trunk, 0, size, (byte) 0);
			}
		}

		/** Grows the trees over a square of a face's map ({@code side} blocks each way from (x0, z0)); false for none. */
		boolean grow(long seed, CubeFace face, int x0, int z0, int side, Land land) {
			int seaTop = land.seaTop();
			boolean any = false;

			for (int gx = Math.floorDiv(x0 - REACH, GRID); gx <= Math.floorDiv(x0 + side + REACH, GRID); gx++) {
				for (int gz = Math.floorDiv(z0 - REACH, GRID); gz <= Math.floorDiv(z0 + side + REACH, GRID); gz++) {
					// As many chances as the thickest woods have, till the biome of one says there are fewer.
					double chances = MOST_PER_CELL;

					for (int k = 0; k < chances; k++) {
						long spot = PlanetUnderground.hash(seed + 0x7EE6 + 16L * k, gx, face.ordinal(), gz);
						int x = gx * GRID + (int) (spot & 3), z = gz * GRID + (int) (spot >>> 2 & 3);
						double roll = PlanetUnderground.unit(PlanetUnderground.hash(seed + 0x7EE5 + 16L * k, gx, face.ordinal(), gz));
						int foot = roll < MOST_PER_CELL - k ? land.footAt(x, z) : PlanetTerrain.NO_GROUND;

						if (foot == PlanetTerrain.NO_GROUND) {
							continue;
						}

						PlanetBiome biome = land.biomeAt(x, z, foot);
						Planting planting = PLANTINGS.get(biome);

						if (planting == null) {
							break;
						}

						chances = planting.perCell;
						boolean swamp = biome == PlanetBiome.SWAMP || biome == PlanetBiome.MANGROVE_SWAMP;

						if (roll >= planting.perCell - k || (swamp ? foot < seaTop - WADING : foot <= seaTop) || land.steepAt(x, z, foot)) {
							continue;
						}

						Kind kind = Planting.pick(planting.kinds, planting.upTo, PlanetUnderground.unit(PlanetUnderground.hash(seed + 0x7EE7 + 16L * k, gx, face.ordinal(), gz)));

						if (biome == PlanetBiome.BAMBOO_JUNGLE && PlanetUnderground.unit(spot) >= room(kind, land.bambooAt(x, z))) {
							continue;
						}

						if (!any) {
							begin(x0, z0, side);
							any = true;
						}

						int h = Math.floorMod((int) (spot >>> 4 & 0xFFFFF), kind.heights), variant = (int) (spot >>> 24 & 0xFFFF) % VARIANTS;
						stand(kind, kind.shapes[h][variant], x, z, foot, land.snowsAt(biome, x, foot + kind.least + h + 1, z), spot >>> 28);
					}
				}
			}

			return any;
		}

		/**
		 * Stands bamboo in the same square's bamboo jungles, where there is no tree over it.
		 *
		 * @param any whether trees grow there at all ({@link #grow})
		 * @return whether anything does now
		 */
		boolean bamboo(long seed, CubeFace face, int x0, int z0, int side, Land land, boolean any) {
			int seaTop = land.seaTop();

			for (int x = x0; x < x0 + side; x++) {
				for (int z = z0; z < z0 + side; z++) {
					if (PlanetUnderground.unit(PlanetUnderground.hash(seed + 0x7EEA, x, face.ordinal(), z)) >= land.bambooAt(x, z)) {
						continue;
					}

					int foot = land.footAt(x, z);

					if (foot == PlanetTerrain.NO_GROUND || foot <= seaTop || land.biomeAt(x, z, foot) != PlanetBiome.BAMBOO_JUNGLE || land.steepAt(x, z, foot)) {
						continue;
					}

					if (!any) {
						begin(x0, z0, side);
						any = true;
					}

					int at = (x - x0) * side + z - z0;

					if (high[at] == 0) {
						low[at] = foot;
						high[at] = foot + Kind.BAMBOO.least + Math.floorMod((int) (PlanetUnderground.hash(seed + 0x7EEB, x, face.ordinal(), z) >>> 32), Kind.BAMBOO.heights);
						kind[at] = (byte) Kind.BAMBOO.ordinal();
						snowy[at] = false;
					}
				}
			}

			return any;
		}

		private void stand(Kind of, Shape shape, int x, int z, int foot, boolean snow, long roll) {
			for (int n = 0; n < shape.x.length; n++) {
				int a = x + shape.x[n] - x0, b = z + shape.z[n] - z0;

				if (a < 0 || a >= side || b < 0 || b >= side || shape.maybe[n] && (roll >>> (n & 31) & 1) == 0) {
					continue;
				}

				int at = a * side + b, from = foot + shape.low[n], to = foot + shape.high[n];

				if (high[at] == 0 || to > high[at]) {
					// Over another tree's: one crown, if they meet, else it hides the lower one.
					low[at] = high[at] != 0 && from <= high[at] + 1 ? Math.min(from, low[at]) : from;
					high[at] = to;
					kind[at] = (byte) of.ordinal();
					snowy[at] = snow;
				} else if (to >= low[at] - 1) {
					low[at] = Math.min(from, low[at]);
				}
			}

			for (int k = 0; k < (of.wide ? 4 : 1); k++) {
				int a = x + (k >> 1) - x0, b = z + (k & 1) - z0;

				if (a >= 0 && a < side && b >= 0 && b < side) {
					trunk[a * side + b] = (byte) (of.ordinal() + 1);
				}
			}
		}
	}
}
