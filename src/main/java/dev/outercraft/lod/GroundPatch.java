package dev.outercraft.lod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.GiantClouds;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * One square patch of a face's ground, for drawing the ground past the loaded chunks in more detail
 * the nearer it is: {@link #CELLS} by {@link #CELLS} columns, each {@code 1 << level} blocks across,
 * standing as blocks do (flat tops, upright sides). At level 0 its columns are the world's own block columns, edges of the cube
 * included: {@link PlanetTerrain#groundOffset} covers the columns past a face's edge, and each column
 * holds only the cells its face owns, so where two faces meet their patches meet as the blocks do.
 * What stands in each column, and what it looks like, is worked out by {@link PatchColumns}, from what the server has told
 * of the real chunks, or from the body's description alone.
 *
 * <p>Patches of a face lie on a grid that starts at {@code -extent} both ways, so a patch of one level
 * is exactly four of the next finer one. Where patches of different levels meet, their heights need
 * not agree, so the sides along a patch's border reach a little further down than their neighbor's
 * top, to leave no gap to see through.
 *
 * <p>Plain arrays only, so it can be built off the render thread.
 *
 * <p>Water is drawn see-through over its floor: the columns of a sea stand up to its floor, and its
 * surface is a quad of its own over them ({@link #water}). A sea's floor is marked (alpha 0 in
 * its color) to be drawn even where the loaded chunks are, which leave it out where the floor is too far
 * below the camera for the game to draw, or is a neighboring face's; drawn a hair farther than it is, the
 * real floor, where there is one, hides it.
 *
 * @param ground its opaque quads: the ground, what stands on it, the undersides of seas' surfaces ({@link #UNDERSIDE}), and walls in the ground ({@link #WALL})
 * @param water the water's surfaces (and its sides where a sea ends)
 * @param plants grass, flowers and the like (since 2026-12-25), one of these ({@link #PLANT}) for each block of one: the block it is in, its tint, and in the
 *     place of a texture its model ({@link Palette#plant})
 */
public record GroundPatch(CubeFace face, int level, int i, int j, Quads ground, Quads water, Quads plants) {
	/** Columns along a side of a patch. */
	public static final int CELLS = 32;

	/** The ways a quad can face, in the face's own coordinates: up, down, and toward +x, -x, +z and -z. */
	public static final int UP = 0, DOWN = 1, EAST = 2, WEST = 3, SOUTH = 4, NORTH = 5;
	/** Or a plant, whose planes are its model's. */
	public static final int PLANT = 6;

	/** How much darker sides and undersides are than tops, as the game shades blocks (its east and west sides darker than north and south), by the way they face. */
	private static final float[] SHADES = {1, 0.5f, 0.6f, 0.6f, 0.8f, 0.8f, 1};

	/** How far below the top of its block water's surface is, and lava's. */
	private static final float WATER_DIP = 1 / 9f;
	/** How far under a sea's top its {@link #UNDERSIDE} is drawn: behind the real water's, seen from outside, where the chunks past an edge are drawn too. */
	private static final float UNDERSIDE_DIP = 1 / 4f;

	/** Water's surface seen from under it (see SeamMeshing.DEEP). */
	private static final int DEEP = 0xFF2E4A82;
	/** What tells the quads of seas' undersides, in place of a texture: they are not ground, and cast no shadow on their seas' floors. */
	public static final int UNDERSIDE = -2;
	/** And the quads of the walls under the ground along the chunks' borders ({@link #walls}), and of a gas giant's sea: they say nothing of how low its ground lies. */
	public static final int WALL = -3;
	/** Patches up to this level have such walls (what they hide is too small to be seen farther off), each as wide as so many columns, and this dimly lit. */
	private static final int WALLED = 1, WALL_COLUMNS = 4, WALL_LIGHT = 4;
	/** The sky light under a gas giant's deck of cloud, about: little comes through its gaps. */
	private static final int UNDER_DECK = 6;
	/** How far under its cells' tops a gas giant's sea of lava is drawn (a little lower than the game's own); how bright, for the dark islands and roots over much of it; and its color where the game's is not known. */
	private static final float LAVA_DIP = 0.25f;
	private static final double SEA_SHOWS = 0.75;
	private static final int PLAIN_LAVA = 0xFFD45A12;

	/** The colors of blocks seen from afar. */
	public interface Palette {
		/** A block's top, tinted as in the biome (grass, leaves, water), opaque ARGB (water's alpha: how much it hides). */
		int top(BlockState state, PlanetBiome biome);

		/** A block's side, likewise. */
		int side(BlockState state, PlanetBiome biome);

		/**
		 * A block's top (or side) tinted as in a biome as the game has it, by its number in the biome registry
		 * + 1 ({@link RealGround#realBiomeOf}); in {@code biome} if that is 0, or the palette does not know it.
		 */
		default int tone(BlockState state, PlanetBiome biome, int realBiome, boolean top) {
			return top ? top(state, biome) : side(state, biome);
		}

		/** {@link #tone}, where the game gives a biome's grass one of two greens by its place (swamps'): the darker one, or the usual one. */
		default int tone(BlockState state, PlanetBiome biome, int realBiome, boolean top, boolean darker) {
			return tone(state, biome, realBiome, top);
		}

		/** The color on average of water's own texture, before any tint (RGB): the game tints that gray, and so must a world's own tint be laid on it. */
		default int water() {
			return 0xFFFFFF;
		}

		/**
		 * The texture a block shows on top (or on its sides), as a number the palette gives it, for drawing
		 * the far ground textured; -1 for none (the quad is then drawn in its color alone).
		 */
		default int sprite(BlockState state, boolean top) {
			return -1;
		}

		/**
		 * What stands on the ground without being part of it (grass, a flower, a torch): a number for its model, as {@link #sprite} gives one
		 * for a texture; -1 for one that is not drawn from afar.
		 */
		default int plant(BlockState state) {
			return -1;
		}

		/** What the game tints such a thing's texture with in a biome (given as {@link #tone} takes it), RGB; white for nothing. */
		default int tint(BlockState state, PlanetBiome biome, int realBiome, boolean darker) {
			return 0xFFFFFF;
		}

		/** Whether open water at a cell of the map freezes over in a biome (given as {@link #tone} takes it), as the game has it. */
		default boolean freezes(PlanetBiome biome, int realBiome, int x, int y, int z) {
			return false;
		}

		/** Whether snow comes to lie at a cell of the map in a biome, on whatever is under it, likewise. */
		default boolean snows(PlanetBiome biome, int realBiome, int x, int y, int z) {
			return false;
		}
	}

	/**
	 * Quads, each level or upright and along the axes of the face's own coordinates (its middle is at (0, half width, 0), and up is y); or plants.
	 *
	 * @param places for each quad, its corner with the least x, y and z, and how far it reaches: along x and z if level, else along
	 *     the ground and up
	 * @param ways which way each faces ({@link #UP} and so on)
	 * @param colors each one's color, its shading included; its alpha 0 for a sea's floor, for water how much it hides, else 255
	 * @param light the light on it as the game would light the block face there: its sky light, 0 to 15 (less
	 *     under water), and 16 times the light given off on the ground there (torches, lanterns, lava; see RealGround)
	 * @param sprites the texture it shows, as the palette numbers them ({@link Palette#sprite}), or -1 for none
	 * @param cells the column it belongs to, {@code a * CELLS + b}
	 */
	public record Quads(int count, float[] places, byte[] ways, int[] colors, byte[] light, int[] sprites, short[] cells) {
		/** Numbers for each quad in {@link #places}. */
		public static final int PLACE = 5;

		/** One of a quad's corners (0 to 3, counter-clockwise seen from its front), along the first of its axes, and along the second: 0 or 1. */
		public static int alongFirst(int way, int corner) {
			return corner == 2 || corner == (turnsFirst(way) ? 1 : 3) ? 1 : 0;
		}

		public static int alongSecond(int way, int corner) {
			return corner == 2 || corner == (turnsFirst(way) ? 3 : 1) ? 1 : 0;
		}

		/** Whether its second corner is along its first axis (else along its second), so that it is seen from the side it faces. */
		private static boolean turnsFirst(int way) {
			return way == DOWN || way == WEST || way == SOUTH;
		}

		/** A quad's corner, in the face's own coordinates (a plant's: of an upright plane across its block). */
		public void corner(int quad, int corner, float[] out) {
			int p = quad * PLACE, way = ways[quad];
			float first = alongFirst(way, corner) * places[p + 3], second = alongSecond(way, corner) * places[p + 4];
			out[0] = places[p] + (way == EAST || way == WEST ? 0 : first);
			out[1] = places[p + 1] + (way >= EAST ? second : 0);
			out[2] = places[p + 2] + (way == EAST || way == WEST || way == PLANT ? first : way < EAST ? second : 0);
		}
	}

	/** Blocks along a side of a patch of the given level. */
	public static int size(int level) {
		return CELLS << level;
	}

	/**
	 * How far out from a face's middle its columns can hold ground: the grid of a face's patches spans {@code [-extent, extent)} both ways. In whole
	 * chunks, so that no column up to a chunk wide is in two: where the game draws one of them and not the other, half of it was
	 * left out, its side with it, and the hill behind was seen through (2026-12-23).
	 */
	public static int extent(PlanetTerrain terrain) {
		return terrain.body().halfWidth() + terrain.pastEdge() + 1 + 15 & ~15;
	}

	/** The coarsest level, at which one patch covers a whole face. */
	public static int topLevel(PlanetTerrain terrain) {
		int level = 0;

		while (size(level) < 2 * extent(terrain)) {
			level++;
		}

		return level;
	}

	/** What each thread makes its patches with. */
	private static final class Bench {
		final PatchColumns columns = new PatchColumns();
		final Builder ground = new Builder(4096), water = new Builder(1024), plants = new Builder(256);
	}

	private static final ThreadLocal<Bench> BENCH = ThreadLocal.withInitial(Bench::new);

	/** A patch without plants. */
	public static GroundPatch build(Universe universe, PlanetTerrain terrain, @Nullable PlanetClimate climate, @Nullable Palette palette, @Nullable Known known,
			CubeFace face, int level, int i, int j, @Nullable Edits edits) {
		return build(universe, terrain, climate, palette, known, face, level, i, j, edits, false);
	}

	/**
	 * @param climate null for a body without a climate (its ground is drawn plain gray, without trees)
	 * @param palette the colors of blocks, or null to color the ground as {@link BodyLod} does
	 * @param known what the server says the chunks really look like (see {@link RealGround}), where it has; null for nothing
	 * @param i which patch along the face's local x, counting from {@code -extent}
	 * @param j which patch along the face's local z
	 * @param edits what players have changed on the ground, or null for nothing
	 * @param planted whether to draw the plants on it (on the finest levels only, see {@link PatchColumns#PLANTED})
	 */
	public static GroundPatch build(Universe universe, PlanetTerrain terrain, @Nullable PlanetClimate climate, @Nullable Palette palette, @Nullable Known known,
			CubeFace face, int level, int i, int j, @Nullable Edits edits, boolean planted) {
		Bench bench = BENCH.get();
		PatchColumns columns = bench.columns;
		Builder quads = bench.ground, water = bench.water, plants = bench.plants;
		columns.fill(universe, terrain, climate, palette, known, face, level, i, j, edits, planted);
		quads.clear();
		water.clear();
		plants.clear();

		int c = 1 << level, e = extent(terrain), r = terrain.body().halfWidth();
		int x0 = -e + i * size(level), z0 = -e + j * size(level);
		// Below this, sides and undersides are deep in the ground of whichever face owns the cells next to
		// them and never seen; near an edge they can be (the cells there are another face's, and may be air).
		int deep = terrain.lowestTop() - 2;
		// Anything seen below the seas' level is seen through their water (in the ground it is hidden), so is lit
		// as deep as it is: also, near an edge, where the water is the neighboring face's (round a column's
		// underside there, or a land column's side), as this face's own columns do not know.
		int seaLevel = terrain.hasSeas() && !terrain.seasAreLava() ? r + PlanetTerrain.SEA_LEVEL_OFFSET : 0;
		water.sprite = palette != null ? palette.sprite(Blocks.WATER.defaultBlockState(), true) : -1;

		for (int a = 0; a < CELLS; a++) {
			for (int b = 0; b < CELLS; b++) {
				int at = PatchColumns.at(a, b), y = columns.top[at], crownLow = columns.crownLow[at], crownTop = columns.crownTop[at];
				boolean crown = crownTop > crownLow;

				if (y == PlanetTerrain.NO_GROUND && !crown) {
					continue;
				}

				float x = x0 + a * c, z = z0 + b * c;
				int bottom = columns.low[at], sea = columns.sea[at];
				// (Near an edge, a tree's crown or a rock can lean out over a column with no ground of this face's.)
				boolean bare = columns.bare[at] || y == PlanetTerrain.NO_GROUND, lacy = crown && !columns.hovers[at] && columns.leafSprite[at] >= 0;
				quads.cell = water.cell = (short) (a * CELLS + b);
				quads.glow = columns.glow[at];

				if (!bare) {
					// A sea's floor is drawn even where the loaded chunks are (where theirs is, it hides this).
					quads.alpha = sea != 0 ? 0 : 0xFF;

					// The ground's (or trunk's) top, unless a crown sits right on it (textured, with holes that show it); under water, lit as deep as it is.
					if (!crown || crownLow > y || lacy) {
						quads.look(columns.topTone[at], columns.topSprite[at], sea != 0 ? under(sea - y) : 15);
						quads.add(UP, x, columns.lava[at] ? y - WATER_DIP : y, z, c, c);
					}

					if (bottom > deep) {
						quads.look(columns.underTone[at], columns.underSprite[at], seaLevel > bottom ? under(seaLevel - bottom) : terrain.isGiant() ? UNDER_DECK : 15);
						quads.add(DOWN, x, bottom, z, c, c);
					}
				}

				// A sea's surface, a ninth of a block down as the game draws it, as see-through as the game's own
				// water (its texture's alpha), so it looks the same as the real water past it. Or the ice on it.
				boolean ice = sea != 0 && columns.frozen[at];

				if (ice) {
					quads.alpha = 0xFF;
					quads.look(columns.waterTone[at], -1, 15);
					quads.add(UP, x, sea, z, c, c);
				} else if (sea != 0) {
					water.alpha = columns.waterTone[at] >>> 24;
					water.look(columns.waterTone[at], water.sprite, 15);
					water.add(UP, x, sea - WATER_DIP, z, c, c);
				}

				if (columns.planted) {
					plants.cell = quads.cell;
					plants.glow = columns.glow[at];
					plants.plants(columns, at, x, sea != 0 ? sea : y, z, c);
				}

				if (crown) {
					quads.alpha = 0xFF;
					quads.glow = columns.hungGlow[at];
					quads.look(columns.crownTone[at], columns.crownSprite[at], 15);
					quads.add(UP, x, crownTop, z, c, c);
					quads.look(columns.leafTone[at], columns.leafSprite[at], 15);

					// Textured, a second layer of leaves a block down, seen through the first's holes, as a crown's are.
					if (lacy && c == 1 && columns.crownSprite[at] == columns.leafSprite[at] && crownTop - 1 > crownLow) {
						quads.add(UP, x, crownTop - 1, z, c, c);
					}

					if (crownLow > y) {
						quads.add(DOWN, x, crownLow, z, c, c);
					}

					if (columns.posts[at] != 0) {
						quads.look(columns.postTone[at], columns.postSprite[at], 15);
						quads.posts(columns.posts[at], x, y, z, c, crownLow - y);
					}
				}

				for (int side = 0; side < 4; side++) {
					int next = at + (side == 0 ? PatchColumns.W : side == 1 ? -PatchColumns.W : side == 2 ? 1 : -1);
					boolean border = side == 0 ? a == CELLS - 1 : side == 1 ? a == 0 : side == 2 ? b == CELLS - 1 : b == 0;
					int nextTop = columns.top[next], nextLow = columns.crownLow[next], nextHigh = columns.crownTop[next];
					// What the neighbor fills: its ground up to here (drawn coarser or finer in another patch, so a little less there), and its
					// crown. (One whose floor is not its face's fills nothing: its cells there are the neighboring face's water.)
					boolean fills = nextTop != PlanetTerrain.NO_GROUND && !columns.bare[next];
					// (A shore of lava goes on down to under its surface, which is lower than its blocks' tops.)
					int to = fills ? (columns.lava[at] ? nextTop : columns.filled(next)) - (border ? 2 * c : 0) : PlanetTerrain.NO_GROUND, from = fills ? Math.min(columns.low[next], columns.hides[next]) : 0;

					if (!bare) {
						int start = Math.max(bottom, deep), waterTop = Math.max(Math.max(sea, columns.sea[next]), seaLevel);
						quads.alpha = sea != 0 ? 0 : 0xFF;
						quads.glow = columns.glow[at];

						// (Mostly it fills all of it, or all but the top: worked out in full only where it does not.)
						if (from <= Math.max(start, deep) && (nextHigh <= nextLow || nextLow >= y)) {
							quads.side(columns, at, side, x, z, c, fills ? Math.max(start, to) : start, y, waterTop);
						} else {
							int[] spans = exposed(start, y, covers(to, from, nextLow, nextHigh, deep));

							for (int s = 0; s < spans.length; s += 2) {
								quads.side(columns, at, side, x, z, c, spans[s], spans[s + 1], waterTop);
							}
						}
					}

					// Where ice ends, its side: a block of it.
					if (ice && (columns.sea[next] < sea || !columns.frozen[next]) && (columns.sea[next] != 0 || nextTop < sea)) {
						int start = columns.sea[next] != 0 || nextTop == PlanetTerrain.NO_GROUND ? sea - 1 : Math.max(sea - 1, nextTop);
						quads.alpha = 0xFF;
						quads.look(columns.waterTone[at], -1, 15);
						quads.upright(side, x, start, z, c, sea - start);
					}

					// Where a sea ends (at its face's edge, or a lower neighbor with no water), the water's side.
					if (sea != 0 && !ice && !bare && columns.sea[next] == 0 && nextTop < sea) {
						int start = nextTop == PlanetTerrain.NO_GROUND ? y : Math.max(y, nextTop);
						water.look(columns.waterTone[at], water.sprite, 15);
						water.upright(side, x, start, z, c, sea - WATER_DIP - start);
					}

					if (crown) {
						quads.alpha = 0xFF;
						quads.glow = columns.hungGlow[at];
						quads.look(columns.leafTone[at], columns.leafSprite[at], 15);

						if (columns.hovers[at]) {
							// (Its top layer's side, and below that its own.)
							int[] spans = exposed(crownLow, crownTop, covers(to, from, nextLow, nextHigh, deep));
							int split = Math.max(crownLow, crownTop - columns.hoverCap[at]);

							for (int s = 0; s < spans.length; s += 2) {
								if (spans[s] < split) {
									quads.look(columns.leafTone[at], columns.leafSprite[at], 15);
									quads.upright(side, x, spans[s], z, c, Math.min(spans[s + 1], split) - spans[s]);
								}

								if (spans[s + 1] > split) {
									int start = Math.max(spans[s], split);
									quads.look(columns.hoverTone[at], columns.hoverSprite[at], 15);
									quads.upright(side, x, start, z, c, spans[s + 1] - start);
								}
							}
						} else if (nextHigh <= nextLow && (!fills || to <= crownLow)) {
							quads.upright(side, x, crownLow, z, c, crownTop - crownLow);
						} else {
							int[] spans = exposed(crownLow, crownTop, covers(to, from, nextLow, nextHigh, deep));

							for (int s = 0; s < spans.length; s += 2) {
								quads.upright(side, x, spans[s], z, c, spans[s + 1] - spans[s]);
							}
						}
					}
				}
			}
		}

		int originX = terrain.body().faceTransform(face).originX(), originZ = terrain.body().faceTransform(face).originZ();
		undersides(quads, columns.sea, c, x0, z0, originX, originZ);

		// (There are no caves in a gas giant's deck; but there is a sea far under it.)
		if (terrain.isGiant()) {
			seaUnderDeck(quads, GiantClouds.of(terrain.body()).seaTop(), palette == null ? PLAIN_LAVA : palette.top(Blocks.LAVA.defaultBlockState(), PlanetBiome.PLAINS), c, x0, z0);
		} else if (level <= WALLED) {
			walls(quads, columns, c, x0, z0, originX, originZ, deep);
		}

		return new GroundPatch(face, level, i, j, quads.done(), water.done(), plants.done());
	}

	/**
	 * A gas giant's sea of lava, far under its deck of cloud, for its gaps: from space and from high over it one looked right through it, at the
	 * sky on its other side (until 2026-12-24). A few quads a patch, up to where the neighboring faces' begin, as bright by night as by day. They are drawn even where
	 * the game draws the chunks, as a sea's floor is: it draws its own over them where it reaches that far down.
	 */
	private static void seaUnderDeck(Builder quads, int top, int tone, int c, int x0, int z0) {
		int step = Math.max(16, 8 * c), size = CELLS * c;
		quads.alpha = 0;
		quads.glow = 15;
		quads.look(BodyLod.mix(0, tone & 0xFFFFFF, SEA_SHOWS), WALL, 15);

		for (int a = 0; a < size; a += step) {
			for (int b = 0; b < size; b += step) {
				int x = Math.max(x0 + a, -top), z = Math.max(z0 + b, -top), wide = Math.min(x0 + a + step, top) - x, along = Math.min(z0 + b + step, top) - z;

				if (wide > 0 && along > 0) {
					quads.cell = (short) (a / c * CELLS + b / c);
					quads.add(UP, x, top - LAVA_DIP, z, wide, along);
				}
			}
		}
	}

	/**
	 * Walls under the ground along the borders of the map's chunks, each facing out of its chunk, from as deep as anything is seen up to
	 * where its columns' own sides begin. The ground hides them, but for where the chunks the game draws end at one: a cave or
	 * a ravine open toward it was a hole in the land there, with the sky in it (found on 2026-12-23).
	 */
	private static void walls(Builder quads, PatchColumns columns, int c, int x0, int z0, int originX, int originZ, int deep) {
		quads.alpha = 0xFF;
		quads.glow = 0;

		for (int side = 0; side < 4; side++) {
			boolean alongZ = side < 2, outward = side % 2 == 0;
			int next = (alongZ ? PatchColumns.W : 1) * (outward ? 1 : -1), across0 = alongZ ? originX + x0 : originZ + z0, along0 = alongZ ? originZ + z0 : originX + x0;

			for (int n = 0; n < CELLS; n++) {
				if (Math.floorMod(across0 + (outward ? n + 1 : n) * c, 16) != 0) {
					continue;
				}

				boolean border = n == (outward ? CELLS - 1 : 0);

				for (int m = 0, end; m < CELLS; m = end) {
					int from = deep, to = Integer.MAX_VALUE;

					// As high as the lowest of its columns, and only as deep as all of them, and those past the border, are ground.
					for (end = m; end < CELLS && end < m + WALL_COLUMNS && (end == m || Math.floorMod(along0 + end * c, 16) != 0); end++) {
						int at = alongZ ? PatchColumns.at(n, end) : PatchColumns.at(end, n), past = at + next;
						boolean ground = columns.top[at] != PlanetTerrain.NO_GROUND && !columns.bare[at] && columns.top[past] != PlanetTerrain.NO_GROUND && !columns.bare[past];
						from = Math.max(from, Math.max(columns.low[at], columns.low[past]));
						to = ground ? Math.min(to, Math.min(columns.filled(at), columns.filled(past) - (border ? 2 * c : 0))) : Integer.MIN_VALUE;

						if (!ground) {
							end++;
							break;
						}
					}

					if (to > from) {
						int a = alongZ ? n : m, b = alongZ ? m : n;
						quads.cell = (short) (a * CELLS + b);
						quads.look(columns.underTone[PatchColumns.at(a, b)], WALL, WALL_LIGHT);
						quads.add(EAST + side, x0 + (a + (side == 0 ? 1 : 0)) * c, from, z0 + (b + (side == 2 ? 1 : 0)) * c, (end - m) * c, to - from);
					}
				}
			}
		}
	}

	/**
	 * The undersides of seas' surfaces, seen only from under them: from this face's sea, the neighbor's surface at the
	 * edge, where real water reflects the dark deep rather than letting the sky through. Opaque, with the ground (or the sky
	 * shows through all the same). One quad for as much of a sea as lies in one chunk of the map (the chunks the game draws are left out
	 * for a camera in the water, which sees through it). A little under the surface, and as much short of the edge, so that nothing of it
	 * stands out of this face's sea there.
	 */
	private static void undersides(Builder quads, int[] sea, int c, int x0, int z0, int originX, int originZ) {
		boolean[] done = null;
		quads.alpha = 0xFF;
		quads.glow = 0;
		quads.look(DEEP, UNDERSIDE, 15);

		for (int a = 0; a < CELLS; a++) {
			for (int b = 0; b < CELLS; b++) {
				int height = sea[PatchColumns.at(a, b)];

				if (height == 0 || done != null && done[a * CELLS + b]) {
					continue;
				}

				done = done == null ? new boolean[CELLS * CELLS] : done;
				int endA = sameChunk(a, originX + x0, c), endB = sameChunk(b, originZ + z0, c), wide = 1, along = 0;

				while (b + wide < endB && sea[PatchColumns.at(a, b + wide)] == height && !done[a * CELLS + b + wide]) {
					wide++;
				}

				for (boolean whole = true; whole && a + along < endA; along += whole ? 1 : 0) {
					for (int k = 0; k < wide && whole; k++) {
						whole = sea[PatchColumns.at(a + along, b + k)] == height && !done[(a + along) * CELLS + b + k];
					}

					for (int k = 0; k < wide && whole; k++) {
						done[(a + along) * CELLS + b + k] = true;
					}
				}

				float edge = height - UNDERSIDE_DIP, x = Math.max(x0 + a * c, -edge), z = Math.max(z0 + b * c, -edge);
				float acrossX = Math.min(x0 + (a + along) * c, edge) - x, acrossZ = Math.min(z0 + (b + wide) * c, edge) - z;

				if (acrossX > 0 && acrossZ > 0) {
					quads.cell = (short) (a * CELLS + b);
					quads.add(DOWN, x, edge, z, acrossX, acrossZ, 1);
				}
			}
		}
	}

	/** The first column after {@code column} along an axis that is in another chunk of the map than it, or not in the patch. */
	private static int sameChunk(int column, int start, int c) {
		int end = column + 1;

		while (end < CELLS && Math.floorDiv(start + end * c, 16) == Math.floorDiv(start + column * c, 16)) {
			end++;
		}

		return end;
	}

	/**
	 * The brightest light given off in a cell {@code c} blocks a side from (px0, pz0) in the world, as the
	 * server's summaries have it: column by column within a chunk, and by each whole chunk's brightest
	 * (worked out once, in {@code chunkGlow}) for cells of whole chunks, and to know which chunks have any.
	 *
	 * @param hung of what hovers over the ground there, not of the ground (in cells of whole chunks, of either)
	 */
	static int glowIn(Known known, int px0, int pz0, int c, boolean hung, Map<Long, Integer> chunkGlow) {
		int glow = 0;

		if (c < 16) {
			long chunk = ChunkPos.pack(px0 >> 4, pz0 >> 4);

			if (brightest(known, chunk, chunkGlow) == 0) {
				return 0;
			}

			int @Nullable [] real = known.chunk(chunk);

			// (Let go of since, as the player leaves the world.)
			if (real == null) {
				return 0;
			}

			for (int x = px0; x < px0 + c; x++) {
				for (int z = pz0; z < pz0 + c; z++) {
					int number = real[((x & 15) + 16 * (z & 15)) * RealGround.PER_COLUMN + 7];
					glow = Math.max(glow, hung ? RealGround.hungGlowOf(number) : RealGround.glowOf(number));
				}
			}

			return glow;
		}

		for (int cx = px0 >> 4; cx < (px0 + c) >> 4; cx++) {
			for (int cz = pz0 >> 4; cz < (pz0 + c) >> 4; cz++) {
				glow = Math.max(glow, brightest(known, ChunkPos.pack(cx, cz), chunkGlow));
			}
		}

		return glow;
	}

	/** The brightest light given off in a chunk, 0 if not known. */
	private static int brightest(Known known, long chunk, Map<Long, Integer> chunkGlow) {
		return chunkGlow.computeIfAbsent(chunk, k -> {
			int @Nullable [] real = known.chunk(k);
			int most = 0;

			if (real != null) {
				for (int column = 0; column < 256; column++) {
					int number = real[column * RealGround.PER_COLUMN + 7];
					most = Math.max(most, Math.max(RealGround.glowOf(number), RealGround.hungGlowOf(number)));
				}
			}

			return most;
		});
	}

	/** What the server has said chunks really look like (see {@link RealGround}). */
	public interface Known {
		/** A chunk's summary, by its position in the world ({@link ChunkPos#pack}); null if not known. */
		int @Nullable [] chunk(long pos);
	}

	/** The sky light this far under water's surface: one less a block of water, as the game has it. */
	static int under(int depth) {
		return Math.max(0, 15 - depth);
	}

	/**
	 * What a neighboring column fills, as pairs of from and to: its ground (its cells {@code [bottom, top)},
	 * and everything below them if they reach down to where nothing is seen) and its crown.
	 */
	static int[] covers(int top, int bottom, int crownLow, int crownTop, int deep) {
		int[] covers = new int[4];
		int count = 0;

		if (top != PlanetTerrain.NO_GROUND) {
			covers[count++] = bottom > deep ? bottom : Integer.MIN_VALUE;
			covers[count++] = top;
		}

		if (crownTop > crownLow) {
			covers[count++] = crownLow;
			covers[count++] = crownTop;
		}

		return Arrays.copyOf(covers, count);
	}

	/** The heights {@code [from, to)} less those covered (pairs of from and to), as pairs of from and to, lowest first. */
	static int[] exposed(int from, int to, int[] covers) {
		int[] spans = {from, to};
		int count = from < to ? 2 : 0;

		for (int k = 0; k + 1 < covers.length; k += 2) {
			int coverFrom = covers[k], coverTo = covers[k + 1];
			int[] next = new int[count + 2];
			int kept = 0;

			for (int s = 0; s + 1 < count; s += 2) {
				int a = spans[s], b = spans[s + 1];

				if (coverTo <= a || coverFrom >= b) {
					next[kept++] = a;
					next[kept++] = b;
					continue;
				}

				if (a < coverFrom) {
					next[kept++] = a;
					next[kept++] = coverFrom;
				}

				if (coverTo < b) {
					next[kept++] = coverTo;
					next[kept++] = b;
				}
			}

			spans = next;
			count = kept;
		}

		return Arrays.copyOf(spans, count);
	}

	/** Quads as they are made; used again for the next patch. */
	private static final class Builder {
		private float[] places;
		private byte[] ways, light;
		private int[] colors, sprites;
		private short[] cells;
		private int count;
		/** The alpha of the quads added from now on, the light given off where they are, the texture they show and the column they belong to. */
		int alpha = 0xFF, glow, sprite = -1;
		short cell;
		private int color, sky = 15;

		Builder(int room) {
			places = new float[room * Quads.PLACE];
			ways = new byte[room];
			light = new byte[room];
			colors = new int[room];
			sprites = new int[room];
			cells = new short[room];
		}

		void clear() {
			count = 0;
			alpha = 0xFF;
			glow = 0;
			sky = 15;
		}

		/** What the quads added from now on look like: their color before shading, their texture, and the sky light on them. */
		void look(int color, int sprite, int sky) {
			this.color = color;
			this.sprite = sprite;
			this.sky = sky;
		}

		void add(int way, float x, float y, float z, float first, float second) {
			add(way, x, y, z, first, second, SHADES[way]);
		}

		void add(int way, float x, float y, float z, float first, float second, float shade) {
			if (count == colors.length) {
				places = Arrays.copyOf(places, places.length * 2);
				ways = Arrays.copyOf(ways, ways.length * 2);
				light = Arrays.copyOf(light, light.length * 2);
				colors = Arrays.copyOf(colors, colors.length * 2);
				sprites = Arrays.copyOf(sprites, sprites.length * 2);
				cells = Arrays.copyOf(cells, cells.length * 2);
			}

			int p = count * Quads.PLACE;
			places[p] = x;
			places[p + 1] = y;
			places[p + 2] = z;
			places[p + 3] = first;
			places[p + 4] = second;
			ways[count] = (byte) way;
			colors[count] = alpha << 24 | (shade == 1 ? color : BodyLod.mix(0, color & 0xFFFFFF, shade)) & 0xFFFFFF;
			light[count] = (byte) (sky | glow << 4);
			sprites[count] = sprite;
			cells[count++] = cell;
		}

		/** The side of a column {@code c} blocks wide from (x, z), toward +x, -x, +z or -z, from a height up. */
		void upright(int side, float x, float from, float z, int c, float height) {
			if (height > 0) {
				add(EAST + side, side == 0 ? x + c : x, from, side == 2 ? z + c : z, c, height);
			}
		}

		/** The plants on a column {@code c} blocks wide from (x, z), which stand at {@code foot}. */
		void plants(PatchColumns columns, int at, float x, int foot, float z, int c) {
			for (int k = 0; k < c * c; k++) {
				int plant = at * PatchColumns.PLANTS + k;

				for (int up = 0; up < columns.plantHigh[plant]; up++) {
					int model = columns.plantModel[2 * plant + (up == 0 ? 0 : 1)];

					if (model >= 0) {
						look(columns.plantTint[plant], model, 15);
						add(PLANT, x + k / c, foot + up, z + k % c, 1, 1);
					}
				}
			}
		}

		/** The trunks in a column {@code c} blocks wide from (x, z): the box round the blocks they stand in (a bit each, by rows along z). */
		void posts(int blocks, float x, float from, float z, int c, float height) {
			int westmost = c, eastmost = 0, northmost = c, southmost = 0;

			for (int k = 0; k < c * c; k++) {
				if ((blocks >> k & 1) != 0) {
					westmost = Math.min(westmost, k / c);
					eastmost = Math.max(eastmost, k / c + 1);
					northmost = Math.min(northmost, k % c);
					southmost = Math.max(southmost, k % c + 1);
				}
			}

			int wide = eastmost - westmost, deep = southmost - northmost;
			add(EAST, x + eastmost, from, z + northmost, deep, height);
			add(WEST, x + westmost, from, z + northmost, deep, height);
			add(SOUTH, x + westmost, from, z + southmost, wide, height);
			add(NORTH, x + westmost, from, z + northmost, wide, height);
		}

		/**
		 * A column's side between two heights: its top block's, and what is under that; a wide one's (drawn as one) of both, by how
		 * much of each there is. Under water (beside or in a sea), lit as deep as it is.
		 */
		void side(PatchColumns columns, int at, int side, float x, float z, int c, int from, int to, int waterTop) {
			if (from >= to) {
				return;
			}

			if (columns.lava[at] && to == columns.top[at]) {
				look(columns.sideTone[at], columns.sideSprite[at], 15);
				upright(side, x, --to, z, c, 1 - WATER_DIP);

				if (from == to) {
					return;
				}
			}

			int split = columns.top[at] - columns.cap[at];

			if (c > 1) {
				double above = Math.clamp((double) (to - split) / (to - from), 0, 1);
				boolean mostly = above >= 0.5;
				int tone = above >= 1 ? columns.sideTone[at] : BodyLod.mix(columns.underTone[at] & 0xFFFFFF, columns.sideTone[at] & 0xFFFFFF, above);
				lit(side, x, z, c, from, to, waterTop, tone, mostly ? columns.sideSprite[at] : columns.underSprite[at]);
				return;
			}

			boolean same = columns.sideTone[at] == columns.underTone[at] && columns.sideSprite[at] == columns.underSprite[at];

			if (same || split <= from) {
				lit(side, x, z, c, from, to, waterTop, columns.sideTone[at], columns.sideSprite[at]);
			} else {
				lit(side, x, z, c, from, Math.min(split, to), waterTop, columns.underTone[at], columns.underSprite[at]);

				if (split < to) {
					lit(side, x, z, c, split, to, waterTop, columns.sideTone[at], columns.sideSprite[at]);
				}
			}
		}

		/** Part of a side: what of it is under water, lit as deep as that is, apart from what is over it. */
		private void lit(int side, float x, float z, int c, int from, int to, int waterTop, int tone, int sprite) {
			int dry = Math.clamp(waterTop, from, to);

			if (dry > from) {
				look(tone, sprite, under(waterTop - (from + dry) / 2));
				upright(side, x, from, z, c, dry - from);
			}

			if (to > dry) {
				look(tone, sprite, 15);
				upright(side, x, dry, z, c, to - dry);
			}
		}

		Quads done() {
			return new Quads(count, Arrays.copyOf(places, count * Quads.PLACE), Arrays.copyOf(ways, count), Arrays.copyOf(colors, count), Arrays.copyOf(light, count),
					Arrays.copyOf(sprites, count), Arrays.copyOf(cells, count));
		}
	}

	/**
	 * What players have changed on a body's ground, as the far model hears of it (see {@link FarChanges#shown}),
	 * looked up by column.
	 */
	public record Edits(int halfWidth, int tile, int tilesPerSide, Map<Integer, int[]> byTile) {
		/** @param changes as {@link BodyLod#patched} takes them; null or empty for none */
		public static @Nullable Edits of(BodySpec body, int @Nullable [] changes) {
			if (changes == null || changes.length < 3) {
				return null;
			}

			int r = body.halfWidth(), tile = BodyLod.tileSize(r, BodyLod.DETAILED);
			Map<Integer, int[]> byTile = new HashMap<>();

			for (int k = 0; k + 2 < changes.length; k += 3) {
				byTile.put(changes[k], new int[] {changes[k + 1], changes[k + 2]});
			}

			return new Edits(r, tile, 2 * r / tile, byTile);
		}

		/**
		 * Where on the body two of these (of the same body; null for nothing changed) differ, tile by tile: the face, the first of its
		 * columns (x and z, from the face's middle), and how many a side.
		 */
		public static List<int[]> between(@Nullable Edits one, @Nullable Edits other) {
			Edits some = one != null ? one : other;

			if (some == null) {
				return List.of();
			}

			Map<Integer, int[]> before = one == null ? Map.of() : one.byTile, after = other == null ? Map.of() : other.byTile;
			Set<Integer> tiles = new HashSet<>(before.keySet());
			tiles.addAll(after.keySet());
			List<int[]> areas = new ArrayList<>();
			int n = some.tilesPerSide;

			for (int tile : tiles) {
				if (!Arrays.equals(before.get(tile), after.get(tile))) {
					areas.add(new int[] {tile / (n * n), tile / n % n * some.tile - some.halfWidth, tile % n * some.tile - some.halfWidth, some.tile});
				}
			}

			return areas;
		}

		/** The change to the far model's tile a column of the face's map is in: its color (alpha: how much of it has changed) and how far its ground has moved; or null. */
		int @Nullable [] at(CubeFace face, int lx, int lz) {
			int n = tilesPerSide;
			return byTile.get(face.ordinal() * n * n + (lx + halfWidth) / tile * n + (lz + halfWidth) / tile);
		}
	}
}
