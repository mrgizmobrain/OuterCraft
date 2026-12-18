package dev.outercraft.lod;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * One square patch of a face's ground, for drawing the ground past the loaded chunks in more detail
 * the nearer it is: {@link #CELLS} by {@link #CELLS} columns, each {@code 1 << level} blocks across,
 * standing as blocks do (flat tops, upright sides), worked out from the body's description alone as
 * {@link BodyLod} is. At level 0 its columns are the world's own block columns, edges of the cube
 * included: {@link PlanetTerrain#groundOffset} covers the columns past a face's edge, and each column
 * holds only the cells its face owns, so where two faces meet their patches meet as the blocks do.
 * Coarser columns stand for the block column in their middle. A column is colored as the block the
 * generator puts on top of it looks (given a {@link Palette}), and trees stand on it from {@link FarTrees}.
 *
 * <p>Patches of a face lie on a grid that starts at {@code -extent} both ways, so a patch of one level
 * is exactly four of the next finer one. Where patches of different levels meet, their heights need
 * not agree, so the sides along a patch's border reach a little further down than their neighbor's
 * top, to leave no gap to see through.
 *
 * <p>Plain arrays only, so it can be built off the render thread.
 *
 * <p>Water is drawn see-through over its floor: the columns of a sea stand up to its floor, and its
 * surface is a quad of its own over them ({@link #waterPositions}). A sea's floor is marked (alpha 0 in
 * its color) to be drawn even where the loaded chunks are, which leave it out where the floor is too far
 * below the camera for the game to draw, or is a neighboring face's; drawn a hair farther than it is, the
 * real floor, where there is one, hides it.
 *
 * @param positions x, y, z of the four corners of every opaque quad (counter-clockwise seen from its front), in the body's own coordinates
 * @param colors one RGB color per corner (the same for a quad's four), shading of sides included; alpha 0 for a sea's floor, else 255
 * @param light the light at each corner as the game would light the block face there: its sky light, 0 to 15 (less
 *     under water), and 16 times the light given off on the real ground there (torches, lanterns, lava; see RealGround)
 * @param waterPositions likewise for the water's surfaces (and its sides where a sea ends)
 * @param waterColors likewise, their alpha how much they hide
 * @param waterLight likewise
 * @param sprites for each opaque quad, the texture it shows, as the palette numbers them ({@link Palette#sprite}), or -1 for none
 * @param cells for each opaque quad, the column it belongs to, {@code a * CELLS + b}
 * @param waterSprites likewise for the water's quads
 * @param waterCells likewise
 */
public record GroundPatch(CubeFace face, int level, int i, int j, float[] positions, int[] colors, int[] light, float[] waterPositions, int[] waterColors, int[] waterLight,
		int[] sprites, int[] cells, int[] waterSprites, int[] waterCells) {
	/** Columns along a side of a patch. */
	public static final int CELLS = 32;

	/** How much darker sides and undersides are than tops, as the game shades blocks (its east and west sides darker than north and south). */
	private static final float SHADE_X = 0.6f, SHADE_Z = 0.8f, SHADE_BELOW = 0.5f;

	/** Leaves seen from afar are darker than their texture: the gaps between them show the shade inside the crown. */
	private static final double LEAF_SHADE = 0.8;

	/** How far below the top of its block water's surface is. */
	private static final float WATER_DIP = 1 / 9f;

	/** Snow on a crown's top. */
	private static final int SNOW = 0xFFF4F8FB;
	/** How much a snowy crown's top is snow from afar: speckled, as the real ones, mostly green. */
	private static final double SNOWY_LEAVES = 0.35;

	/** What to draw where no palette is given (tests): leaves and logs. */
	private static final int PLAIN_LEAVES = 0xFF3C6E2C, PLAIN_LOG = 0xFF6B5236;

	/** The colors of blocks seen from afar. */
	public interface Palette {
		/** A block's top, tinted as in the biome (grass, leaves, water), opaque ARGB. */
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

		/**
		 * The texture a block shows on top (or on its sides), as a number the palette gives it, for drawing
		 * the far ground textured; -1 for none (the quad is then drawn in its color alone).
		 */
		default int sprite(BlockState state, boolean top) {
			return -1;
		}
	}

	public int quadCount() {
		return colors.length / 4;
	}

	public int waterQuadCount() {
		return waterColors.length / 4;
	}

	/**
	 * How far down a sea's column hides its neighbors' sides: all the way (so none is drawn under its floor),
	 * as if its floor were the top of solid ground, whichever face's cells are under it.
	 */
	private static final int SEA_BED = Integer.MIN_VALUE / 2;

	/** How much water's surface hides where no palette says (as the game's water texture does, about). */
	private static final int PLAIN_WATER_ALPHA = 0xB4;

	/** Water's surface seen from under it (see SeamMeshing.DEEP), and how much it hides. */
	private static final int DEEP = 0xFF2E4A82;

	/**
	 * Over this many blocks a column, water's color is blended with its neighbors', as the game blends
	 * biomes' colors over a few blocks (wider columns already stand for that much).
	 */
	private static final int WATER_BLEND = 2;

	/** A sea column's water color averaged with the sea columns round it. */
	private static int blend(int[] tones, int[] sea, int at, int w) {
		int red = 0, green = 0, blue = 0, count = 0;

		for (int da = -1; da <= 1; da++) {
			for (int db = -1; db <= 1; db++) {
				int next = at + da * w + db;

				if (next >= 0 && next < tones.length && sea[next] != 0 && (Math.abs(next % w - at % w) <= 1)) {
					red += (tones[next] >> 16) & 0xFF;
					green += (tones[next] >> 8) & 0xFF;
					blue += tones[next] & 0xFF;
					count++;
				}
			}
		}

		return tones[at] & 0xFF000000 | (red / count) << 16 | (green / count) << 8 | blue / count;
	}

	/** Water drawn with no palette (tests). */
	private static final int PLAIN_WATER = 0xFF3F76E4;

	/** Blocks along a side of a patch of the given level. */
	public static int size(int level) {
		return CELLS << level;
	}

	/** How far out from a face's middle its columns can hold ground: the grid of a face's patches spans {@code [-extent, extent)} both ways. */
	public static int extent(PlanetTerrain terrain) {
		return terrain.body().halfWidth() + terrain.maxRise() + 1;
	}

	/** The coarsest level, at which one patch covers a whole face. */
	public static int topLevel(PlanetTerrain terrain) {
		int level = 0;

		while (size(level) < 2 * extent(terrain)) {
			level++;
		}

		return level;
	}

	/**
	 * @param climate null for a body without a climate (its ground is drawn plain gray, without trees)
	 * @param palette the colors of blocks, or null to color the ground as {@link BodyLod} does
	 * @param known what the server says the chunks really look like (see {@link RealGround}), where it has; null for nothing
	 * @param i which patch along the face's local x, counting from {@code -extent}
	 * @param j which patch along the face's local z
	 * @param edits what players have changed on the ground, or null for nothing
	 */
	public static GroundPatch build(Universe universe, PlanetTerrain terrain, @Nullable PlanetClimate climate, @Nullable Palette palette, @Nullable Known known,
			CubeFace face, int level, int i, int j, @Nullable Edits edits) {
		BodySpec body = terrain.body();
		// As the world looks: its blocks and tints (Phase 8e).
		palette = palette == null ? null : LookedPalette.of(palette, universe.look(body));
		int c = 1 << level, e = extent(terrain), r = body.halfWidth();
		int x0 = -e + i * size(level), z0 = -e + j * size(level);
		FaceTransform map = body.faceTransform(face);
		// The patch's columns and a ring of its neighbors' round them (only their shapes are needed).
		int w = CELLS + 2;
		int[] ground = new int[w * w], top = new int[w * w], low = new int[w * w];
		// For a sea's column, the height of its water's surface (its column stands to its floor).
		int[] sea = new int[w * w];
		// How far down a column hides its neighbors' sides: as far as it reaches, but for a sea's, all the way (see SEA_BED).
		int[] hides = new int[w * w];
		// A sea whose floor is below the cells its face holds (the neighbor's sea, wrapping round the edge): only its water is drawn.
		boolean[] bare = new boolean[w * w];
		int[] crownLow = new int[w * w], crownTop = new int[w * w];
		boolean[] crowned = new boolean[w * w], trunk = new boolean[w * w], snowy = new boolean[w * w];
		PlanetBiome[] biomes = new PlanetBiome[w * w];
		// The biome at each column's top, which tints grass, leaves and water: as the server stores it (by the
		// point itself, not the column's ground: under a sea, the water's own), where known.
		PlanetBiome[] tints = new PlanetBiome[w * w];
		// The same, as the game has it (see RealGround#realBiomeOf), 0 where not known.
		int[] realTints = new int[w * w];
		// A sea's water color, blended with its neighbors' (see WATER_BLEND).
		int[] waterTones = new int[w * w];
		// What tops the column and its crown, where known (from the server, or a tree's own); otherwise worked out from the generator.
		BlockState[] topState = new BlockState[w * w], crownState = new BlockState[w * w];
		int[] edited = new int[w * w];
		double[] share = new double[w * w];
		// The brightest light the real ground gives off in each cell (torches, lanterns, lava), lighting its top at night; and each chunk's.
		int[] glow = new int[w * w];
		java.util.Map<Long, Integer> chunkGlow = new java.util.HashMap<>();

		dev.outercraft.worldgen.GiantClouds giant = terrain.isGiant() ? dev.outercraft.worldgen.GiantClouds.of(body) : null;
		Vector3d direction = new Vector3d();

		for (int a = -1; a <= CELLS; a++) {
			for (int b = -1; b <= CELLS; b++) {
				int at = (a + 1) * w + b + 1, lx = x0 + a * c + c / 2, lz = z0 + b * c + c / 2;
				top[at] = ground[at] = PlanetTerrain.NO_GROUND;
				hides[at] = Integer.MAX_VALUE;
				boolean inner = a >= 0 && a < CELLS && b >= 0 && b < CELLS;

				if (lx < -e || lx >= e || lz < -e || lz >= e) {
					continue;
				}

				int held = PlanetTerrain.lowestHeld(lx, lz);
				int px = map.originX() + lx, pz = map.originZ() + lz;
				// Past the face's edge the map's cells are shared with the neighbor's, which draws them: worked out as from the seed there.
				boolean inMap = lx >= -r && lx < r && lz >= -r && lz < r;
				int @Nullable [] real = known == null || !inMap ? null : known.chunk(ChunkPos.pack(px >> 4, pz >> 4));

				int col = ((px & 15) + 16 * (pz & 15)) * RealGround.PER_COLUMN;

				// What the server says is there (where it found nothing, the cells are its neighbor's, near an edge: worked out from the seed).
				if (real != null && real[col + 1] != 0) {
					if (r + real[col] <= held) {
						continue;
					}

					ground[at] = real[col];
					top[at] = r + real[col];
					low[at] = held;

					// Under water, the column stands to the floor (the seed's where the server found none: the cells are a neighboring face's).
					if (Block.stateById(real[col + 1]).is(net.minecraft.world.level.block.Blocks.WATER)) {
						int floor = real[col + 6] != 0 ? real[col + 5] : Math.min(real[col] - 1, terrain.groundOffset(face, lx, lz));

						// Near an edge the floor can be below the cells this face holds: they are the neighbor's, its sea
						// wrapping round the edge, and the neighbor's own far ground shows its floor there.
						sea[at] = top[at];
						ground[at] = floor;
						top[at] = r + floor;
						low[at] = Math.min(held, top[at] - 1);
						hides[at] = SEA_BED;
						bare[at] = top[at] <= held;
					}

					if (real[col + 4] != 0) {
						crowned[at] = true;
						crownLow[at] = r + real[col + 2];
						crownTop[at] = r + real[col + 3];

						// Its trunk, up to the crown, in single-block columns (coarser ones stand for many: no single trunk among them).
						if (real[col + 8] != 0 && c == 1 && sea[at] == 0 && crownLow[at] > top[at]) {
							trunk[at] = true;
							top[at] = crownLow[at];
						}
					}

					int tint = RealGround.biomeOf(real[col + 7]);
					tints[at] = tint > 0 ? PlanetBiome.values()[tint - 1] : null;
					realTints[at] = RealGround.realBiomeOf(real[col + 7]);

					if (inner) {
						glow[at] = glowIn(known, px - c / 2, pz - c / 2, c, chunkGlow);
					}

					if (inner) {
						// The biome is the generator's, from the ground as the seed has it (under a sea, its floor; not the water, which would make it land).
						biomes[at] = climate == null ? null : climate.surfaceBiome(face, lx, lz, terrain.groundOffset(face, lx, lz));
						topState[at] = trunk[at] ? Block.stateById(real[col + 8]) : sea[at] == 0 ? Block.stateById(real[col + 1]) : real[col + 6] != 0 ? Block.stateById(real[col + 6]) : null;
						crownState[at] = crowned[at] ? Block.stateById(real[col + 4]) : null;
					}

					continue;
				}

				int offset = terrain.groundOffset(face, lx, lz);

				if (offset == PlanetTerrain.NO_GROUND) {
					continue;
				}

				// A gas giant's deck: a slab from its base up to its top, as high as its clumps are thick there, with
				// gaps where it has none (rather than a level shell at its highest, as its ground is otherwise taken to be).
				if (giant != null) {
					terrain.surfacePoint(face, lx, lz, 0, direction);
					offset = giant.deckTopAt(direction.x, direction.y, direction.z);

					if (offset == Integer.MIN_VALUE) {
						continue;
					}
				}

				int @Nullable [] edit = edits != null && inMap ? edits.at(face, lx, lz) : null;

				if (edit != null) {
					share[at] = (edit[0] >>> 24) / 255.0;
					edited[at] = edit[0];
					offset += (int) Math.round(edit[1] * share[at]);
				}

				// Seas are drawn at their water level (in the face's own map; past its edge the neighbor's map holds them).
				int surface = inMap && terrain.hasSeas() ? Math.max(offset, PlanetTerrain.SEA_LEVEL_OFFSET) : offset;

				// A column near an edge whose ground is all below the cells its face owns holds none.
				if (r + surface <= held) {
					continue;
				}

				ground[at] = offset;
				top[at] = r + surface;
				low[at] = giant != null ? Math.min(Math.max(held, giant.deckBase()), top[at] - 1) : held;

				// A sea (not lava): the column stands to its floor (unless the floor's cells are a neighboring face's, near an edge).
				if (surface > offset && !terrain.seasAreLava()) {
					sea[at] = top[at];
					top[at] = r + offset;
					low[at] = Math.min(held, top[at] - 1);
					hides[at] = SEA_BED;
					bare[at] = top[at] <= held;
				}

				if (climate == null) {
					continue;
				}

				PlanetBiome biome = climate.surfaceBiome(face, lx, lz, offset);
				biomes[at] = biome;
				// The biome at the top cell itself (the water's, over a sea), as the server works it out.
				Rot90 toBody = face.localToBody();
				double ty = r + (sea[at] != 0 ? sea[at] - r : top[at] - r) - 0.5;
				tints[at] = climate.biomeAt(toBody.applyX(lx + 0.5, ty, lz + 0.5), toBody.applyY(lx + 0.5, ty, lz + 0.5), toBody.applyZ(lx + 0.5, ty, lz + 0.5));

				// Trees from the seed on dry ground, where the biome grows them (not on what players have changed).
				if (edit == null && offset > PlanetTerrain.SEA_LEVEL_OFFSET && FarTrees.grows(biome)) {
					FarTrees.Crown crown = FarTrees.crownAt(body.seed(), face, lx, lz, biome);

					if (crown != null) {
						crowned[at] = true;
						crownLow[at] = top[at] + crown.bottom();
						crownTop[at] = top[at] + crown.height() + 1;
						snowy[at] = crown.snowy();

						if (palette != null && inner) {
							crownState[at] = crown.kind().leaves.get().defaultBlockState();
						}

						// Coarser columns stand for many: no single trunk among them.
						if (crown.trunk() && c == 1) {
							trunk[at] = true;
							top[at] = crownLow[at];

							if (palette != null && inner) {
								topState[at] = crown.kind().log.get().defaultBlockState();
							}
						}
					}
				}
			}
		}

		for (int at = 0; at < w * w; at++) {
			PlanetBiome tint = tints[at] != null ? tints[at] : biomes[at];

			if (sea[at] != 0) {
				waterTones[at] = palette != null && tint != null ? palette.tone(net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(), tint, realTints[at], true)
						: PLAIN_WATER_ALPHA << 24 | PLAIN_WATER & 0xFFFFFF;
			}
		}

		Quads quads = new Quads(face.localToBody()), water = new Quads(face.localToBody());
		// Below this, sides and undersides are deep in the ground of whichever face owns the cells next to
		// them and never seen; near an edge they can be (the cells there are another face's, and may be air).
		int deep = r - terrain.maxDepth() - 2;
		// Anything seen below the seas' level is seen through their water (in the ground it is hidden), so is lit
		// as deep as it is: also, near an edge, where the water is the neighboring face's (round a column's
		// underside there, or a land column's side), as this face's own columns do not know.
		int seaLevel = terrain.hasSeas() && !terrain.seasAreLava() ? r + PlanetTerrain.SEA_LEVEL_OFFSET : 0;
		Vector3d point = new Vector3d();
		int waterSprite = palette != null ? palette.sprite(net.minecraft.world.level.block.Blocks.WATER.defaultBlockState(), true) : -1;

		for (int a = 0; a < CELLS; a++) {
			for (int b = 0; b < CELLS; b++) {
				int at = (a + 1) * w + b + 1;

				if (top[at] == PlanetTerrain.NO_GROUND) {
					continue;
				}

				int lx = x0 + a * c + c / 2, lz = z0 + b * c + c / 2;
				int topColor, sideColor, topSprite = -1, sideSprite = -1;
				quads.cell = water.cell = a * CELLS + b;

				PlanetBiome tint = tints[at] != null ? tints[at] : biomes[at];

				if (topState[at] != null && palette != null && tint != null) {
					topColor = palette.tone(topState[at], tint, realTints[at], true);
					sideColor = palette.tone(topState[at], tint, realTints[at], false);
					topSprite = palette.sprite(topState[at], true);
					sideSprite = palette.sprite(topState[at], false);
				} else if (trunk[at]) {
					topColor = sideColor = PLAIN_LOG;
				} else {
					int[] tones = groundColors(universe, terrain, climate, palette, face, lx, lz, ground[at], biomes[at], steep(ground, at, w, c), sea[at] != 0, point);
					topColor = tones[0];
					sideColor = tones[1];
					topSprite = tones[2];
					sideSprite = tones[3];
				}

				if (edited[at] != 0) {
					topColor = 0xFF000000 | BodyLod.mix(topColor & 0xFFFFFF, edited[at] & 0xFFFFFF, share[at]);
					sideColor = 0xFF000000 | BodyLod.mix(sideColor & 0xFFFFFF, edited[at] & 0xFFFFFF, share[at]);
				}

				float x = x0 + a * c, z = z0 + b * c;
				int y = top[at], bottom = low[at];
				boolean crown = crowned[at] && crownTop[at] > crownLow[at];
				// Its leaves textured, with their holes (see the crown below): the ground under them shows through.
				int crownSprite = crown && crownState[at] != null && palette != null ? palette.sprite(crownState[at], true) : -1;

				// A sea's floor is drawn even where the loaded chunks are (where theirs is, it hides this).
				quads.alpha = sea[at] != 0 ? 0 : 0xFF;

				// The ground's (or trunk's) top, unless a crown sits right on it; under water, lit as deep as it is.
				if (!bare[at] && (!crown || crownLow[at] > y || crownSprite >= 0)) {
					// (A star's ground is all lit by its lava.)
					quads.light = (sea[at] != 0 ? under(sea[at] - y) : 15) | (body.isStar() ? 15 : glow[at]) << 4;
					quads.sprite = topSprite;
					quads.add(x, y, z, 0, 0, c, c, 0, 0, topColor, 1);
					quads.light = 15;
				}

				// A sea's surface, a ninth of a block down as the game draws it, as see-through as the game's own
				// water (its texture's alpha), so it looks the same as the real water past it.
				int waterTone = 0;

				if (sea[at] != 0) {
					waterTone = c > WATER_BLEND ? waterTones[at] : blend(waterTones, sea, at, w);
					water.alpha = waterTone >>> 24;
					water.sprite = waterSprite;
					water.add(x, sea[at] - WATER_DIP, z, 0, 0, c, c, 0, 0, waterTone, 1);
					// Its underside, seen only from under it: from this face's sea, the neighbor's surface at the
					// edge, where real water reflects the dark deep rather than letting the sky through. Opaque,
					// with the ground (or the sky shows through it all the same).
					int floorAlpha = quads.alpha;
					quads.alpha = 0xFF;
					quads.sprite = -1;
					quads.add(x, sea[at] - WATER_DIP, z, c, 0, 0, 0, 0, c, DEEP, 1);
					quads.alpha = floorAlpha;
				}

				if (bottom > deep && !bare[at]) {
					quads.light = seaLevel > bottom ? under(seaLevel - bottom) : 15;
					quads.sprite = sideSprite;
					quads.add(x, bottom, z, c, 0, 0, 0, 0, c, sideColor, SHADE_BELOW);
					quads.light = 15;
				}

				int leaves = 0;
				quads.alpha = 0xFF;

				if (crown) {
					leaves = crownState[at] != null && palette != null && tint != null ? palette.tone(crownState[at], tint, realTints[at], true) : PLAIN_LEAVES;
					quads.sprite = crownSprite;

					// Drawn in its color alone, darker for the gaps; textured, its holes show what is under them.
					if (crownSprite < 0) {
						leaves = 0xFF000000 | BodyLod.mix(0, leaves & 0xFFFFFF, LEAF_SHADE);
					}

					int leavesTop = snowy[at] ? 0xFF000000 | BodyLod.mix(leaves & 0xFFFFFF, SNOW & 0xFFFFFF, SNOWY_LEAVES) : leaves;
					quads.add(x, crownTop[at], z, 0, 0, c, c, 0, 0, leavesTop, 1);

					// Textured, a second layer of leaves a block down, seen through the first's holes, as a crown's are.
					if (crownSprite >= 0 && crownTop[at] - 1 > crownLow[at]) {
						quads.add(x, crownTop[at] - 1, z, 0, 0, c, c, 0, 0, leaves, 1);
					}

					if (crownLow[at] > y) {
						quads.add(x, crownLow[at], z, c, 0, 0, 0, 0, c, leaves, SHADE_BELOW);
					}
				}

				// The sides toward each neighbor: +x, -x, +z, -z.
				for (int side = 0; side < 4; side++) {
					int da = side == 0 ? 1 : side == 1 ? -1 : 0, db = side == 2 ? 1 : side == 3 ? -1 : 0;
					int next = (a + da + 1) * w + b + db + 1;
					boolean border = a + da < 0 || a + da >= CELLS || b + db < 0 || b + db >= CELLS;
					int skirt = border ? 2 * c : 0;
					boolean nextCrown = crowned[next] && crownTop[next] > crownLow[next];
					// A neighbor whose floor is not its face's covers nothing (its cells there are the neighboring face's water).
					int[] covers = bare[next] ? covers(PlanetTerrain.NO_GROUND, 0, 0, 0, 0, deep)
							: covers(top[next], Math.min(low[next], hides[next]), nextCrown ? crownLow[next] : 0, nextCrown ? crownTop[next] : 0, skirt, deep);
					quads.alpha = sea[at] != 0 ? 0 : 0xFF;

					if (!bare[at]) {
						quads.sprite = sideSprite;
						side(quads, side, x, z, c, exposed(Math.max(bottom, deep), y, covers), sideColor, y, Math.max(Math.max(sea[at], sea[next]), seaLevel));
					}

					// Where a sea ends (at its face's edge, or a lower neighbor with no water), the water's side.
					if (sea[at] != 0 && !bare[at] && sea[next] == 0 && (top[next] == PlanetTerrain.NO_GROUND || top[next] < sea[at])) {
						int from = top[next] == PlanetTerrain.NO_GROUND ? y : Math.max(y, top[next]);
						side(water, side, x, z, c, new int[] {from, sea[at]}, waterTone, sea[at] - WATER_DIP, 0);
					}

					quads.alpha = 0xFF;

					if (crown) {
						quads.sprite = crownSprite;
						side(quads, side, x, z, c, exposed(crownLow[at], crownTop[at], covers), leaves, crownTop[at], 0);
					}
				}
			}
		}

		return new GroundPatch(face, level, i, j, quads.positions(), quads.colors(), quads.lights(), water.positions(), water.colors(), water.lights(),
				quads.sprites(), quads.cells(), water.sprites(), water.cells());
	}

	/** What the server has said chunks really look like (see {@link RealGround}). */
	/**
	 * The brightest light given off in a cell {@code c} blocks a side from (px0, pz0) in the world, as the
	 * server's summaries have it: column by column within a chunk, and by each whole chunk's brightest
	 * (worked out once, in {@code chunkGlow}) for cells of whole chunks.
	 */
	static int glowIn(Known known, int px0, int pz0, int c, java.util.Map<Long, Integer> chunkGlow) {
		int glow = 0;

		if (c < 16) {
			int @Nullable [] real = known.chunk(ChunkPos.pack(px0 >> 4, pz0 >> 4));

			if (real == null) {
				return 0;
			}

			for (int x = px0; x < px0 + c; x++) {
				for (int z = pz0; z < pz0 + c; z++) {
					glow = Math.max(glow, RealGround.glowOf(real[((x & 15) + 16 * (z & 15)) * RealGround.PER_COLUMN + 7]));
				}
			}

			return glow;
		}

		for (int cx = px0 >> 4; cx < (px0 + c) >> 4; cx++) {
			for (int cz = pz0 >> 4; cz < (pz0 + c) >> 4; cz++) {
				long key = ChunkPos.pack(cx, cz);
				glow = Math.max(glow, chunkGlow.computeIfAbsent(key, k -> {
					int @Nullable [] real = known.chunk(k);
					int most = 0;

					if (real != null) {
						for (int column = 0; column < 256; column++) {
							most = Math.max(most, RealGround.glowOf(real[column * RealGround.PER_COLUMN + 7]));
						}
					}

					return most;
				}));
			}
		}

		return glow;
	}

	public interface Known {
		/** A chunk's summary, by its position in the world ({@link ChunkPos#pack}); null if not known. */
		int @Nullable [] chunk(long pos);
	}

	/** The colors of a column's top and sides: of the block the generator puts on top, or as {@link BodyLod} colors the ground. */
	private static int[] groundColors(Universe universe, PlanetTerrain terrain, @Nullable PlanetClimate climate, @Nullable Palette palette, CubeFace face, int lx, int lz,
			int ground, @Nullable PlanetBiome biome, boolean steep, boolean floor, Vector3d point) {
		BodySpec body = terrain.body();

		// A star's: its lava sea, and its outcrops' netherrack (Phase 7d).
		if (body.isStar()) {
			if (ground <= PlanetTerrain.SEA_LEVEL_OFFSET) {
				return new int[] {BodyLod.STAR_LAVA, BodyLod.STAR_LAVA, -1, -1};
			}

			BlockState rock = net.minecraft.world.level.block.Blocks.NETHERRACK.defaultBlockState();
			return palette != null ? new int[] {palette.top(rock, PlanetBiome.values()[0]), palette.side(rock, PlanetBiome.values()[0]), palette.sprite(rock, true), palette.sprite(rock, false)}
					: new int[] {BodyLod.STAR_ROCK, BodyLod.STAR_ROCK, -1, -1};
		}

		if (palette != null && biome != null) {
			BlockState state = UniverseChunkGenerator.topState(universe, body, face, lx, lz, ground, steep, floor);

			if (state != null) {
				return new int[] {palette.top(state, biome), palette.side(state, biome), palette.sprite(state, true), palette.sprite(state, false)};
			}
		}

		int tint = 0xFF808080;

		if (climate != null) {
			terrain.surfacePoint(face, lx, lz, ground, point);
			tint = BodyLod.groundColor(body, terrain, climate, point.x, point.y, point.z, ground);
		}

		return new int[] {tint, tint, -1, -1};
	}

	/** Whether a column is a crag, as the generator judges it (see {@link UniverseChunkGenerator#STEEP_RISE}), its neighbors being {@code c} blocks off. */
	private static boolean steep(int[] ground, int at, int w, int c) {
		int here = ground[at];

		if (here <= PlanetTerrain.SEA_LEVEL_OFFSET + 1) {
			return false;
		}

		int west = ground[at - w], east = ground[at + w], north = ground[at - 1], south = ground[at + 1];

		if (west == PlanetTerrain.NO_GROUND || east == PlanetTerrain.NO_GROUND || north == PlanetTerrain.NO_GROUND || south == PlanetTerrain.NO_GROUND) {
			return false;
		}

		int rise = UniverseChunkGenerator.STEEP_RISE * c;
		return Math.abs(east - west) >= rise || Math.abs(south - north) >= rise;
	}

	/** Draws a column's side toward one neighbor (+x, -x, +z, -z) over the heights given, as pairs of from and to, none of it above the ceiling (a water column's surface). */
	private static void side(Quads quads, int side, float x, float z, int c, int[] spans, int color, float ceiling, int waterLevel) {
		for (int s = 0; s + 1 < spans.length; s += 2) {
			// Under water (beside or in a sea), lit as deep as it is: the part under the surface apart from the part over it.
			if (waterLevel > spans[s] && waterLevel < spans[s + 1]) {
				side(quads, side, x, z, c, new int[] {spans[s], waterLevel}, color, ceiling, waterLevel);
				side(quads, side, x, z, c, new int[] {waterLevel, spans[s + 1]}, color, ceiling, 0);
				continue;
			}

			float from = spans[s], height = Math.min(spans[s + 1], ceiling) - spans[s];

			if (height <= 0) {
				continue;
			}

			int light = quads.light;
			quads.light = waterLevel > spans[s] ? under(waterLevel - (spans[s] + Math.min(spans[s + 1], waterLevel)) / 2) : light;

			switch (side) {
				case 0 -> quads.add(x + c, from, z, 0, height, 0, 0, 0, c, color, SHADE_X);
				case 1 -> quads.add(x, from, z, 0, 0, c, 0, height, 0, color, SHADE_X);
				case 2 -> quads.add(x, from, z + c, c, 0, 0, 0, height, 0, color, SHADE_Z);
				default -> quads.add(x, from, z, 0, height, 0, c, 0, 0, color, SHADE_Z);
			}

			quads.light = light;
		}
	}

	/** The sky light this far under water's surface: one less a block of water, as the game has it. */
	static int under(int depth) {
		return Math.max(0, 15 - depth);
	}

	/**
	 * What a neighboring column fills, as pairs of from and to: its ground (its cells {@code [bottom, top)},
	 * and everything below them if they reach down to where nothing is seen) and its crown.
	 *
	 * @param skirt how much lower than its top the neighbor's ground is taken to be (for a neighbor in another patch, which may be drawn coarser or finer)
	 */
	static int[] covers(int top, int bottom, int crownLow, int crownTop, int skirt, int deep) {
		int[] covers = new int[4];
		int count = 0;

		if (top != PlanetTerrain.NO_GROUND) {
			covers[count++] = bottom > deep ? bottom : Integer.MIN_VALUE;
			covers[count++] = top - skirt;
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

	/** Quads in a face's local coordinates, put into the body's. */
	private static final class Quads {
		private final Rot90 toBody;
		private float[] positions = new float[4096 * 12];
		private int[] colors = new int[4096 * 4];
		private int count;
		/** The alpha given the quads added from now on, and their sky light. */
		int alpha = 0xFF, light = 15;
		private int[] lights = new int[4096 * 4];
		/** The texture (as the palette numbers them) and the column given the quads added from now on. */
		int sprite = -1, cell;
		private int[] sprites = new int[4096], cells = new int[4096];

		Quads(Rot90 toBody) {
			this.toBody = toBody;
		}

		/** The quad from (x, y, z) along u then v: counter-clockwise seen from the side u × v points to. */
		void add(float x, float y, float z, float ux, float uy, float uz, float vx, float vy, float vz, int color, float shade) {
			if (count == colors.length / 4) {
				positions = Arrays.copyOf(positions, positions.length * 2);
				colors = Arrays.copyOf(colors, colors.length * 2);
				lights = Arrays.copyOf(lights, lights.length * 2);
				sprites = Arrays.copyOf(sprites, sprites.length * 2);
				cells = Arrays.copyOf(cells, cells.length * 2);
			}

			sprites[count] = sprite;
			cells[count] = cell;

			int shaded = alpha << 24 | (shade == 1 ? color : BodyLod.mix(0, color & 0xFFFFFF, shade)) & 0xFFFFFF;

			for (int corner = 0; corner < 4; corner++) {
				float px = x, py = y, pz = z;

				if (corner == 1 || corner == 2) {
					px += ux;
					py += uy;
					pz += uz;
				}

				if (corner >= 2) {
					px += vx;
					py += vy;
					pz += vz;
				}

				int p = (count * 4 + corner) * 3;
				positions[p] = (float) toBody.applyX(px, py, pz);
				positions[p + 1] = (float) toBody.applyY(px, py, pz);
				positions[p + 2] = (float) toBody.applyZ(px, py, pz);
				colors[count * 4 + corner] = shaded;
				lights[count * 4 + corner] = light;
			}

			count++;
		}

		float[] positions() {
			return Arrays.copyOf(positions, count * 12);
		}

		int[] colors() {
			return Arrays.copyOf(colors, count * 4);
		}

		int[] lights() {
			return Arrays.copyOf(lights, count * 4);
		}

		int[] sprites() {
			return Arrays.copyOf(sprites, count);
		}

		int[] cells() {
			return Arrays.copyOf(cells, count);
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

		/** The change to the far model's tile a column of the face's map is in: its color (alpha: how much of it has changed) and how far its ground has moved; or null. */
		int @Nullable [] at(CubeFace face, int lx, int lz) {
			int n = tilesPerSide;
			return byTile.get(face.ordinal() * n * n + (lx + halfWidth) / tile * n + (lz + halfWidth) / tile);
		}
	}
}
