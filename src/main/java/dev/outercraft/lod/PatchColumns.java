package dev.outercraft.lod;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.GiantClouds;
import dev.outercraft.worldgen.GroundDensity;
import dev.outercraft.worldgen.GroundTops;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetClimate;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.PlanetUnderground;

/**
 * What stands in each column of a {@link GroundPatch}, and in the ring of its neighbors' round it (their shapes only): its
 * ground, the sea over it, the trees on it, and what each of those looks like. As the server has told of the real chunks where
 * it has ({@link RealGround}), else from the seed: the generator's own blocks, trees from {@link FarTrees}, and snow and ice
 * where the game would lay them.
 *
 * <p>Columns one block wide are the world's own. Wider ones stand for many: for a chunk told of, some of its columns' average; from
 * the seed, the ground at their middle, and as much of the trees over them as there is. Two blocks wide, a crown is still a crown
 * where it covers half the column; wider, trees raise the ground they stand on and color it, by how much of it they cover.
 *
 * <p>Arrays used again for the next patch: one thread's.
 */
final class PatchColumns implements FarTrees.Land {
	/** Columns along a side, the ring's included. */
	static final int W = GroundPatch.CELLS + 2;
	private static final int ALL = W * W;

	/** From so many blocks a column, the ground's height is about right rather than exact ({@link PlanetTerrain#roughOffset}). */
	static final int ROUGH = 4;
	/** From so many blocks a column, trees are part of the ground they stand on; and from so many, their biome says how much of it they cover. */
	private static final int MASSED = 4, BROAD = 8;
	/** Trees covering this much of a wide column raise it by their whole height, and this little not at all. */
	private static final double ALL_WOODS = 0.6, NO_WOODS = 0.15;

	/** Rocks floating over the ground are drawn up to so many blocks a column: wider ones than that are wider than they are. */
	private static final int ROCKS = 8;

	/** Leaves drawn without their texture are darker than its average: the gaps between them show the shade inside the crown. */
	private static final double LEAF_SHADE = 0.8;
	/** And with it a little (measured against real woods): the game shades their hollows. Bamboo's it lights as if all of them faced up. */
	private static final double CROWN_SHADE = 0.92, BAMBOO_SHADE = 1.25;
	/** Where bamboo takes more than this much of the ground, most of it is podzol (as the game lays round every fifth stalk). */
	private static final double PODZOL_UNDER = 0.15;
	/** How much of a wide column of snowy trees is snow, seen from above. */
	private static final double SNOWY_WOODS = 0.7;
	/** How much ice hides of the water under it (as its texture is see-through), and how bright that is there against its own color, as its dark floor shows through it. */
	private static final double ICE_HIDES = 0.7, UNDER_ICE = 0.66;
	/** Water's surface, how much of it is seen (as the game's water texture is see-through), and leaves, logs and ice, where no palette says (tests). */
	private static final int PLAIN_WATER = 0xB43F76E4, PLAIN_LEAVES = 0xFF3C6E2C, PLAIN_LOG = 0xFF6B5236, PLAIN_ICE = 0xFF91B7FD;
	/** Over this many blocks a column, water's color is blended with its neighbors', as the game blends biomes' over a few blocks (wider ones already stand for that much). */
	private static final int WATER_BLEND = 2;

	/**
	 * How far down a sea's column hides its neighbors' sides: all the way (so none is drawn under its floor),
	 * as if its floor were the top of solid ground, whichever face's cells are under it.
	 */
	private static final int SEA_BED = Integer.MIN_VALUE / 2;

	/** The top of what stands in each column, in blocks over the body's middle (its ground's, or a trunk's on it, or a sea's floor); {@link PlanetTerrain#NO_GROUND} for nothing. */
	final int[] top = new int[ALL];
	/** Its lowest cell the face holds; and how far down it hides its neighbors' sides: that far, but for a sea's, all the way. */
	final int[] low = new int[ALL], hides = new int[ALL];
	/** For a sea's column, its water's top; else 0. */
	final int[] sea = new int[ALL];
	/**
	 * Whether its top is ice, a lid a block thick over its water: from the open water beside it (or, at an edge, a neighboring face's) the
	 * floor goes on under it. A frozen world's seas, all ice, stand as solid ground instead ({@link #sea} 0): there is nowhere to look under them from.
	 */
	final boolean[] frozen = new boolean[ALL];
	/** A sea whose floor is below the cells its face holds (the neighbor's sea, wrapping round the edge): only its water is drawn. */
	final boolean[] bare = new boolean[ALL];
	/** Where the leaves over a column begin and end; the end is 0 for none. */
	final int[] crownLow = new int[ALL], crownTop = new int[ALL];
	/** What is over a column is no crown but something else hovering there, as a floating rock; and how many blocks down from its top its sides show its top block. */
	final boolean[] hovers = new boolean[ALL];
	final int[] hoverCap = new int[ALL];

	// What the patch's own columns look like: each part's color, and its texture as the palette numbers them (-1 for none).
	final int[] topTone = new int[ALL], topSprite = new int[ALL];
	/** A column's sides: down to {@link #cap} blocks under its top (its top block, or the trees it stands for), and below that. */
	final int[] sideTone = new int[ALL], sideSprite = new int[ALL], underTone = new int[ALL], underSprite = new int[ALL], cap = new int[ALL];
	final int[] leafTone = new int[ALL], leafSprite = new int[ALL];
	/** A crown's top: its leaves, or the snow on them. */
	final int[] crownTone = new int[ALL], crownSprite = new int[ALL];
	/** The upper sides of something hovering (see {@link #hoverCap}). */
	final int[] hoverTone = new int[ALL], hoverSprite = new int[ALL];
	/** For a column wider than trunks are thick: which of its blocks trunks stand in, up to its crown (a bit each, by rows along z; 0 for none), and what they look like. */
	final int[] posts = new int[ALL], postTone = new int[ALL], postSprite = new int[ALL];
	/** A sea's water (or the ice on it), its alpha how much it hides. */
	final int[] waterTone = new int[ALL];
	/** The brightest light given off on the ground (torches, lanterns, lava), which lights it at night. */
	final int[] glow = new int[ALL];
	/** And of what hovers over it. */
	final int[] hungGlow = new int[ALL];

	/** Plants are drawn on columns up to so many blocks wide; and so many can stand on one. */
	static final int PLANTED = 2, PLANTS = PLANTED * PLANTED;
	/** Whether the patch's are. */
	boolean planted;
	/** For each of a column's blocks (by rows along z), how many blocks high a plant (or the like) stands on it; 0 for none. */
	final byte[] plantHigh = new byte[ALL * PLANTS];
	/** Its model as the palette numbers them, for its lowest block and then for those over it; and what its texture is tinted with. */
	final int[] plantModel = new int[2 * ALL * PLANTS], plantTint = new int[ALL * PLANTS];

	/** The ground's height, as the generator measures it (a sea's floor's). */
	private final int[] ground = new int[ALL];
	private final boolean[] told = new boolean[ALL];
	/** The biome its ground is made by, and the one at its top (over a sea, the water's own), which tints grass, leaves and water; and that as the game has it ({@link RealGround#realBiomeOf}), 0 where not known. */
	private final PlanetBiome[] biomes = new PlanetBiome[ALL], tints = new PlanetBiome[ALL];
	private final int[] realTints = new int[ALL];
	/** Whether its top is lava (a hothouse's or a star's sea, what stands in a volcano's crater, a pool), whose surface lies as far down in its block as water's. */
	final boolean[] lava = new boolean[ALL];
	/** The trunk standing in a column by the seed (one more than its kind's place; 0 for none). */
	private final byte[] trunk = new byte[ALL];
	private final FarTrees.Canopy canopy = new FarTrees.Canopy();
	/** For a wide column, how much of it trees cover, and their color. */
	private final double[] woods = new double[ALL];
	private final int[] woodsTone = new int[ALL];
	/** Each sea column's water in its own color, before they are blended. */
	private final int[] seaTone = new int[ALL];
	/** What players have changed there (see {@link GroundPatch.Edits#at}): its color, and how much of it is. */
	private final int[] edited = new int[ALL];
	private final double[] editedShare = new double[ALL];

	// The patch being worked out.
	private BodySpec body;
	private PlanetTerrain terrain;
	private @Nullable PlanetClimate climate;
	private GroundPatch.@Nullable Palette palette;
	private GroundPatch.@Nullable Known known;
	private GroundPatch.@Nullable Edits edits;
	private @Nullable GroundTops tops;
	private @Nullable GiantClouds giant;
	private CubeFace face;
	private FaceTransform map;
	private int c, r, x0, z0;
	private final Vector3d point = new Vector3d();

	/** See {@link #ownsEdge}. */
	private int ownEdges;
	// The chunk last asked for, and every color, texture and chunk's brightest light asked for: the same few over and over.
	private long lastChunk;
	private int @Nullable [] lastReal;
	/** Whether that one, on a gas giant, has any of its deck in it. */
	private boolean decked;
	private boolean anyChunk;
	private final Long2IntOpenHashMap tones = new Long2IntOpenHashMap(), sprites = new Long2IntOpenHashMap();
	private final Map<Long, Integer> chunkGlow = new HashMap<>();
	/** The chunk last asked about its bamboo, and how much it has; less than 0 for none yet. */
	private long bambooChunk;
	private double bamboo;

	/**
	 * Whether the blocks right on the cube's edge with the face on a side (0 to 3, in the order of {@link GroundPatch}'s ways from EAST on) are this face's own (see
	 * {@link CubeFace#owner}): it draws them then, their outer sides too, as it does the real blocks; else the neighbor does.
	 */
	boolean ownsEdge(int side) {
		return (ownEdges >> side & 1) != 0;
	}

	private static int ownEdges(CubeFace face) {
		int own = 0;

		for (int side = 0; side < 4; side++) {
			Vector3d edge = face.localToBody().apply(new Vector3d(side == 0 ? 1 : side == 1 ? -1 : 0, 1, side == 2 ? 1 : side == 3 ? -1 : 0), new Vector3d());
			own |= CubeFace.owner(edge.x, edge.y, edge.z) == face ? 1 << side : 0;
		}

		return own;
	}

	/** The lowest cell of a column that is this face's to draw: the lowest it holds ({@link PlanetTerrain#lowestHeld}), or the next where that one, right on the edge, is the neighbor's. */
	private int held(int lx, int lz) {
		int x = lx >= 0 ? lx : -lx - 1, z = lz >= 0 ? lz : -lz - 1;
		boolean own = (x < z || ownsEdge(lx >= 0 ? 0 : 1)) && (z < x || ownsEdge(lz >= 0 ? 2 : 3));
		return Math.max(x, z) + (own ? 0 : 1);
	}

	/** Works out a patch's columns (see {@link GroundPatch#build}). */
	void fill(Universe universe, PlanetTerrain terrain, @Nullable PlanetClimate climate, GroundPatch.@Nullable Palette palette, GroundPatch.@Nullable Known known,
			CubeFace face, int level, int i, int j, GroundPatch.@Nullable Edits edits, boolean planted) {
		this.terrain = terrain;
		this.climate = climate;
		this.known = known;
		this.edits = edits;
		this.face = face;
		ownEdges = ownEdges(face);
		body = terrain.body();
		// As the world looks: its blocks and tints (Phase 8e).
		this.palette = palette == null ? null : LookedPalette.of(palette, universe.look(body));
		tops = palette == null || body.isStar() ? null : new GroundTops(universe, body, face);
		giant = terrain.isGiant() ? GiantClouds.of(body) : null;
		map = body.faceTransform(face);
		c = 1 << level;
		r = body.halfWidth();
		this.planted = planted && palette != null && c <= PLANTED;
		int e = GroundPatch.extent(terrain);
		x0 = -e + i * GroundPatch.size(level);
		z0 = -e + j * GroundPatch.size(level);
		clear();

		for (int a = -1; a <= GroundPatch.CELLS; a++) {
			for (int b = -1; b <= GroundPatch.CELLS; b++) {
				int at = at(a, b), lx = x0 + a * c + c / 2, lz = z0 + b * c + c / 2;

				if (lx >= -e && lx < e && lz >= -e && lz < e && !(c == 1 ? tell(at, lx, lz, inner(a, b)) : tellWide(at, lx, lz, inner(a, b)))) {
					grow(at, lx, lz, inner(a, b));
				}
			}
		}

		if (climate != null) {
			plant();
		}

		for (int a = 0; a < GroundPatch.CELLS; a++) {
			for (int b = 0; b < GroundPatch.CELLS; b++) {
				int at = at(a, b);

				if (top[at] != PlanetTerrain.NO_GROUND) {
					if (!told[at]) {
						look(at, x0 + a * c + c / 2, z0 + b * c + c / 2);

						if (hovers[at]) {
							rock(at, x0 + a * c + c / 2, z0 + b * c + c / 2);
						}
					}

					finish(at, a, b);
				} else if (hovers[at] && !told[at]) {
					rock(at, x0 + a * c + c / 2, z0 + b * c + c / 2);
				}
			}
		}

		pour();
		this.palette = null;
		this.known = null;
		this.edits = null;
		tops = null;
		lastReal = null;
	}

	/** Where column (a, b) of the patch is in the arrays. */
	static int at(int a, int b) {
		return (a + 1) * W + b + 1;
	}

	/** How far up a column is filled whole: a block less where its top is {@link #lava}. */
	int filled(int at) {
		return lava[at] ? top[at] - 1 : top[at];
	}

	private static boolean inner(int a, int b) {
		return a >= 0 && a < GroundPatch.CELLS && b >= 0 && b < GroundPatch.CELLS;
	}

	private void clear() {
		Arrays.fill(top, PlanetTerrain.NO_GROUND);
		Arrays.fill(ground, PlanetTerrain.NO_GROUND);
		Arrays.fill(hides, Integer.MAX_VALUE);
		Arrays.fill(low, 0);
		Arrays.fill(sea, 0);
		Arrays.fill(bare, false);
		Arrays.fill(crownTop, 0);
		Arrays.fill(crownLow, 0);
		Arrays.fill(hovers, false);
		Arrays.fill(told, false);
		Arrays.fill(frozen, false);
		Arrays.fill(lava, false);
		Arrays.fill(trunk, (byte) 0);
		Arrays.fill(posts, 0);
		Arrays.fill(biomes, null);
		Arrays.fill(tints, null);
		Arrays.fill(realTints, 0);
		Arrays.fill(woods, 0);
		Arrays.fill(edited, 0);
		Arrays.fill(editedShare, 0);
		Arrays.fill(glow, 0);
		Arrays.fill(hungGlow, 0);
		Arrays.fill(cap, 1);

		if (planted) {
			Arrays.fill(plantHigh, (byte) 0);
		}

		tones.clear();
		sprites.clear();
		chunkGlow.clear();
		anyChunk = false;
		bamboo = -1;
	}

	// ---- From the server ----

	/**
	 * The summary of the chunk a column of the face's map is in; null if the server has not told of it. Past the face's edge too: hills and
	 * trees by an edge reach out over it. (Until 2026-12-24 it was not asked there, and trees at an edge were cut off along it.)
	 */
	private int @Nullable [] real(int lx, int lz) {
		if (known == null) {
			return null;
		}

		long chunk = ChunkPos.pack(map.originX() + lx >> 4, map.originZ() + lz >> 4);

		if (chunk != lastChunk || !anyChunk) {
			anyChunk = true;
			lastChunk = chunk;
			lastReal = known.chunk(chunk);
			decked = giant != null && lastReal != null && RealGround.hasDeck(lastReal);
		}

		return lastReal;
	}

	/** Where a column of the map's numbers start in its chunk's summary. */
	private int numbers(int lx, int lz) {
		return ((map.originX() + lx & 15) + 16 * (map.originZ() + lz & 15)) * RealGround.PER_COLUMN;
	}

	/** A column of a sea: it stands to its floor (this high above the nominal surface), its water apart over it. */
	private void flood(int at, int surface, int floor, int held) {
		sea[at] = r + surface;
		ground[at] = floor;
		top[at] = r + floor;
		// Near an edge the floor can be below the cells this face holds: they are the neighbor's, its sea
		// wrapping round the edge, and the neighbor's own far ground shows its floor there.
		low[at] = Math.min(held, top[at] - 1);
		hides[at] = SEA_BED;
		bare[at] = top[at] <= held;
	}

	/** Where a column's ground begins, as high as this: at the lowest cell its face holds, or a gas giant's deck's base. */
	private int lowest(int held, int top) {
		return giant != null ? Math.min(Math.max(held, giant.deckBase()), top - 1) : held;
	}

	/** The biome a summary has at a column's top. */
	private void tint(int at, int biome) {
		int ours = RealGround.biomeOf(biome);
		tints[at] = ours > 0 ? PlanetBiome.byOrdinal(ours - 1) : biomes[at];
		realTints[at] = RealGround.realBiomeOf(biome);
	}

	/** The biome the generator makes a column's ground by, for what a summary does not say. */
	private @Nullable PlanetBiome madeBy(int lx, int lz) {
		return climate == null ? null : climate.surfaceBiome(face, lx, lz, terrain.roughOffset(face, lx, lz));
	}

	/** Whether there is anything over a column, by its numbers in a summary: leaves, or something hovering. */
	private static boolean isUnder(int[] real, int n) {
		return real[n + 4] != 0 && real[n + 3] > real[n + 2];
	}

	/**
	 * Whether a summary tells all there is to see of a column: its ground; or that it has none, with only a tree's leaves or a rock leaning
	 * out over it or nothing at all, as it can be near a face's edge, where the cells below are the neighboring face's. (Not where it has
	 * something so high over the lowest cell its face holds that its ground was too far down to be found: that is the seed's.)
	 */
	private boolean tells(int[] real, int n, int lx, int lz) {
		// (On a gas giant, one without any deck is as good as none: it can be from before 2026-12-24, with what is far under the deck.)
		if (giant != null) {
			return decked;
		}

		return real[n + 1] != 0 || !isUnder(real, n) || r + real[n + 3] - RealGround.SCAN <= PlanetTerrain.lowestHeld(lx, lz);
	}

	/** The biome of a column with no ground of its own, which tints what leans out over it: as a summary has it, if it does. */
	private void tintOver(int at, int lx, int lz, int height, int biome) {
		if (RealGround.biomeOf(biome) == 0 && climate != null) {
			biomes[at] = biomeUnder(lx, lz, height);
		}

		tint(at, biome);
	}

	/** What stands over a column told of: its leaves, or what hovers there. */
	private void over(int at, int[] real, int n) {
		if (isUnder(real, n)) {
			crownLow[at] = r + real[n + 2];
			crownTop[at] = r + real[n + 3];
			hovers[at] = (real[n + 4] & RealGround.HOVERING) != 0;
		}
	}

	/** And what that looks like. */
	private void showOver(int at, int[] real, int n) {
		if (hovers[at]) {
			hovering(at, Block.stateById(real[n + 4] & RealGround.CROWN_BLOCK), Block.stateById(RealGround.hungSide(real[n + 8])), RealGround.hungCap(real[n + 8]));
		} else if (crownTop[at] != 0) {
			leaves(at, Block.stateById(real[n + 4] & RealGround.CROWN_BLOCK), (real[n + 4] & RealGround.SNOWY_CROWN) != 0);
		}
	}

	/** A column as the server has told of it; false where it has not. */
	private boolean tell(int at, int lx, int lz, boolean inner) {
		int[] real = real(lx, lz);
		int n = numbers(lx, lz), held = held(lx, lz);

		if (real == null || !tells(real, n, lx, lz)) {
			return false;
		}

		told[at] = true;
		BlockState state = Block.stateById(real[n + 1]);
		// Snow lying on the ground is counted as a block of it.
		boolean snow = state.is(Blocks.SNOW);
		int height = snow ? real[n] - 1 : real[n];

		if (real[n + 1] == 0 || r + height <= held) {
			over(at, real, n);

			if (inner && crownTop[at] != 0) {
				tintOver(at, lx, lz, crownTop[at], real[n + 7]);
				showOver(at, real, n);
			}

			return true;
		}

		boolean open = state.is(Blocks.WATER), wet = open;

		if (open) {
			flood(at, height, real[n + 6] != 0 ? real[n + 5] : Math.min(height - 1, terrain.groundOffset(face, lx, lz)), held);
		} else if (iced(state, real[n + 6]) && terrain.groundOffset(face, lx, lz) < height - 1) {
			// (A summary does not say how deep the water under ice is: the seed does.)
			flood(at, height, terrain.groundOffset(face, lx, lz), held);
			wet = frozen[at] = true;
		} else {
			ground[at] = height;
			top[at] = r + height;
			low[at] = lowest(held, top[at]);
			lava[at] = state.is(Blocks.LAVA);
		}

		if (RealGround.biomeOf(real[n + 7]) == 0 && (inner || wet)) {
			biomes[at] = madeBy(lx, lz);
		}

		tint(at, real[n + 7]);

		over(at, real, n);
		BlockState log = null;

		// Its trunk, up to the crown.
		if (real[n + 8] != 0 && !wet && !hovers[at] && crownLow[at] > top[at]) {
			log = Block.stateById(real[n + 8]);
			top[at] = crownLow[at];
		}

		if (!inner) {
			return true;
		}

		showOver(at, real, n);

		if (planted && log == null && (!wet || open && real[n + 9] != RealGround.NOT_SEEN)) {
			plant(at, 0, real[n + 9], state, lx, lz);
		}

		if (log != null) {
			show(at, log, log, log);
		} else if (wet) {
			// (The seed's floor where the server found none: the cells are a neighboring face's, or it is under ice.)
			if (open && real[n + 6] != 0) {
				BlockState floor = Block.stateById(real[n + 6]);
				show(at, floor, floor, floor);
			} else {
				biomes[at] = biomes[at] != null ? biomes[at] : madeBy(lx, lz);
				look(at, lx, lz);
			}
		} else {
			// (Summaries from before 2026-12-23 do not say what is under the top.)
			BlockState under = real[n + 6] != 0 ? Block.stateById(real[n + 6]) : null;

			if (snow) {
				BlockState below = real[n + 5] != 0 ? Block.stateById(real[n + 5]) : null;
				under = under != null ? under : snowy(Blocks.GRASS_BLOCK.defaultBlockState());
				show(at, state, under, below != null ? below : under);
			} else {
				show(at, state, state, under != null ? under : state);
			}
		}

		return true;
	}

	/** Snow and trees on a wide column of chunks told of, summed over some of its columns. */
	private final int[] sums = new int[3], leafSums = new int[3];
	/** What stands on each of its blocks, as their summaries have it, and on what. */
	private final int[] standing = new int[PLANTS];
	private final @Nullable BlockState[] standingOn = new BlockState[PLANTS];

	/**
	 * A column several blocks wide as the server has told of the chunk its middle is in: what most of it is (land or sea), as high as
	 * its columns are on average, and as much under trees; false where it has not told of it.
	 */
	private boolean tellWide(int at, int lx, int lz, boolean inner) {
		int[] real = real(lx, lz);

		if (real == null || !tells(real, numbers(lx, lz), lx, lz)) {
			return false;
		}

		told[at] = true;
		// Whether its middle has ground of this face's: if not, near an edge, there is only what leans out over it.
		boolean based = real[numbers(lx, lz) + 1] != 0;
		int side = Math.min(c, 4), step = c / side, held = held(lx, lz);
		int lands = 0, seas = 0, airs = 0, ices = 0, bed = PlanetTerrain.NO_GROUND, crowns = 0, whites = 0;
		long heights = 0, surfaces = 0, floors = 0, lows = 0, highs = 0;
		BlockState land = null, landSide = null, landUnder = null, floor = null, leaves = null, log = null;
		int landBiome = 0, seaBiome = 0, airBiome = 0, trunks = 0, rocks = 0, rockLows = 0, rockHighs = 0, rockSide = 0;
		BlockState rock = null;
		Arrays.fill(sums, 0);
		Arrays.fill(leafSums, 0);
		Arrays.fill(standingOn, null);

		for (int k = 0; k < side * side; k++) {
			int x = lx - c / 2 + (k / side) * step + step / 2, z = lz - c / 2 + (k % side) * step + step / 2;
			int[] here = real(x, z);
			int n = numbers(x, z);

			if (here == null) {
				continue;
			}

			BlockState state = Block.stateById(here[n + 1]);
			boolean hung = (here[n + 4] & RealGround.HOVERING) != 0;

			if (hung) {
				rocks++;
				rockLows += here[n + 2];
				rockHighs += here[n + 3];
				rock = rock != null ? rock : Block.stateById(here[n + 4] & RealGround.CROWN_BLOCK);
				rockSide = rockSide != 0 ? rockSide : here[n + 8];
			}

			if (iced(state, here[n + 6])) {
				bed = bed == PlanetTerrain.NO_GROUND ? heightAt(lx, lz) : bed;

				if (bed < here[n] - 1) {
					seas++;
					ices++;
					surfaces += here[n];
					floors += bed;
					seaBiome = here[n + 7];
					continue;
				}
			}

			if (state.is(Blocks.WATER)) {
				seas++;
				surfaces += here[n];
				floors += here[n + 6] != 0 ? here[n + 5] : here[n] - 1;
				floor = floor != null || here[n + 6] == 0 ? floor : Block.stateById(here[n + 6]);
				seaBiome = here[n + 7];
				continue;
			}

			if (here[n + 1] == 0) {
				airs++;
				airBiome = airBiome == 0 ? here[n + 7] : airBiome;
			} else {
				boolean snow = state.is(Blocks.SNOW);
				lands++;
				heights += snow ? here[n] - 1 : here[n];
				landBiome = landBiome == 0 ? here[n + 7] : landBiome;

				if (land == null) {
					BlockState under = here[n + 6] != 0 ? Block.stateById(here[n + 6]) : null, below = here[n + 5] != 0 ? Block.stateById(here[n + 5]) : null;
					land = state;
					landSide = !snow ? state : under != null ? under : snowy(Blocks.GRASS_BLOCK.defaultBlockState());
					landUnder = snow ? below != null ? below : landSide : under != null ? under : state;
				}

				if (inner) {
					add(sums, toneIn(state, here[n + 7], true, x, z));
				}

				// (A trunk stands where a plant would.)
				if (planted && inner && (hung || here[n + 8] == 0)) {
					standing[k] = here[n + 9];
					standingOn[k] = state;
				}
			}

			if (!hung && isUnder(here, n)) {
				BlockState leaf = Block.stateById(here[n + 4] & RealGround.CROWN_BLOCK);
				crowns++;
				lows += here[n + 2];
				highs += here[n + 3];
				whites += (here[n + 4] & RealGround.SNOWY_CROWN) != 0 ? 1 : 0;
				leaves = leaves == null ? leaf : leaves;

				if (inner) {
					add(leafSums, toneIn(leaf, here[n + 7], true, x, z));
				}

				if (here[n + 8] != 0) {
					trunks |= 1 << k;
					log = Block.stateById(here[n + 8]);
				}
			}
		}

		int of = lands + seas + airs;

		if (based && seas > lands) {
			if (r + Math.round((double) surfaces / seas) <= held) {
				return true;
			}

			int surface = (int) Math.round((double) surfaces / seas);
			flood(at, surface, Math.min(surface - 1, (int) Math.round((double) floors / seas)), held);
			frozen[at] = 2 * ices > seas;
			tint(at, seaBiome);

			if (inner) {
				BlockState bottom = floor != null ? floor : Blocks.GRAVEL.defaultBlockState();
				show(at, bottom, bottom, bottom);
			}

			hang(at, rocks, of, rockLows, rockHighs, rock, rockSide, inner);
			return true;
		}

		int height = lands == 0 ? 0 : (int) Math.round((double) heights / lands);

		// Near an edge, with no ground of this face's.
		if (!based || lands == 0 || r + height <= held) {
			if (crowns + rocks > 0) {
				tintOver(at, lx, lz, r + (crowns > 0 ? (int) Math.round((double) highs / crowns) : rockHighs / rocks), airBiome != 0 ? airBiome : landBiome);
			}

			if (crowns > 0 && c < MASSED) {
				crown(at, (double) crowns / of, r + (double) lows / crowns, r + (double) highs / crowns);

				if (inner && crownTop[at] != 0) {
					leaves(at, leaves, whites * 2 > crowns);
				}
			}

			hang(at, rocks, of, rockLows, rockHighs, rock, rockSide, inner);
			return true;
		}

		ground[at] = height;
		top[at] = r + height;
		low[at] = lowest(held, top[at]);
		lava[at] = land.is(Blocks.LAVA);
		tint(at, landBiome);

		if (inner) {
			show(at, land, landSide, landUnder);
			topTone[at] = average(sums, lands);

			for (int k = 0; planted && k < side * side; k++) {
				if (standingOn[k] != null) {
					plant(at, k, standing[k], standingOn[k], lx - c / 2 + k / side, lz - c / 2 + k % side);
				}
			}
		}

		if (crowns > 0) {
			double share = (double) crowns / of, from = (double) lows / crowns, to = (double) highs / crowns;
			boolean snowy = whites * 2 > crowns;

			if (c < MASSED) {
				crown(at, share, r + from, r + to);

				if (inner && crownTop[at] != 0) {
					leaves(at, leaves, snowy);
					posts(at, trunks, log);
				}
			} else {
				wood(at, share, to - height, inner ? woodsTone(average(leafSums, crowns), snowy) : 0);
			}
		}

		hang(at, rocks, of, rockLows, rockHighs, rock, rockSide, inner);
		return true;
	}

	/** Something hovering over a wide column of chunks told of, if it is over half of it (in the place of trees, for a column with room for only one of the two). */
	private void hang(int at, int count, int of, int lows, int highs, @Nullable BlockState above, int side, boolean inner) {
		if (2 * count < of || above == null) {
			return;
		}

		crownLow[at] = Math.max(Math.max(top[at], sea[at]), r + (int) Math.round((double) lows / count));
		crownTop[at] = r + (int) Math.round((double) highs / count);
		hovers[at] = crownTop[at] > crownLow[at];
		posts[at] = 0;

		if (!hovers[at]) {
			crownTop[at] = 0;
		} else if (inner) {
			hovering(at, above, Block.stateById(RealGround.hungSide(side)), RealGround.hungCap(side));
		}
	}

	private static void add(int[] sums, int tone) {
		sums[0] += tone >> 16 & 0xFF;
		sums[1] += tone >> 8 & 0xFF;
		sums[2] += tone & 0xFF;
	}

	private static int average(int[] sums, int count) {
		return 0xFF000000 | sums[0] / count << 16 | sums[1] / count << 8 | sums[2] / count;
	}

	// ---- From the seed ----

	private int heightAt(int lx, int lz) {
		return c >= ROUGH ? terrain.roughOffset(face, lx, lz) : terrain.groundOffset(face, lx, lz);
	}

	/** A column as the generator makes it. */
	private void grow(int at, int lx, int lz, boolean inner) {
		int offset = heightAt(lx, lz);

		if (offset == PlanetTerrain.NO_GROUND) {
			rockOverNothing(at, lx, lz, held(lx, lz), inner);
			return;
		}

		// A gas giant's deck: a slab from its base up to its top, as high as its clumps are thick there, with
		// gaps where it has none (rather than a level shell at its highest, as its ground is otherwise taken to be).
		if (giant != null) {
			terrain.surfacePoint(face, lx, lz, 0, point);
			offset = giant.deckTopAt(point.x, point.y, point.z);

			if (offset == Integer.MIN_VALUE) {
				return;
			}
		}

		// (Past the face's edge the map's cells are shared with the neighbor's.)
		boolean inMap = lx >= -r && lx < r && lz >= -r && lz < r;
		int @Nullable [] edit = edits != null && inMap ? edits.at(face, lx, lz) : null;

		if (edit != null) {
			editedShare[at] = (edit[0] >>> 24) / 255.0;
			edited[at] = edit[0];
			offset += (int) Math.round(edit[1] * editedShare[at]);
		}

		// Seas are drawn at their water level (in the face's own map; past its edge the neighbor's map holds them); so is the lava in a volcano's crater.
		int surface = inMap && terrain.hasSeas() ? Math.max(offset, PlanetTerrain.SEA_LEVEL_OFFSET) : offset, held = held(lx, lz);
		int lavaTop = terrain.volcanoes() == null ? PlanetTerrain.NO_GROUND : terrain.lavaTop(face, lx, lz, offset);
		boolean wet = surface > offset && !terrain.seasAreLava();
		surface = lavaTop == PlanetTerrain.NO_GROUND ? surface : Math.max(surface, lavaTop);

		// A column near an edge whose ground is all below the cells its face owns holds none.
		if (r + surface <= held) {
			rockOverNothing(at, lx, lz, held, inner);
			return;
		}

		if (climate != null && (inner || wet || c >= BROAD)) {
			biomes[at] = climate.surfaceBiome(face, lx, lz, offset);
			tints[at] = biomeUnder(lx, lz, r + surface);
		}

		long rock = c <= ROCKS ? terrain.rockOver(face, lx, lz) : GroundDensity.NO_ROCK;

		if (rock != GroundDensity.NO_ROCK && r + (int) rock > r + surface) {
			crownLow[at] = r + Math.max(surface, (int) (rock >> 32));
			crownTop[at] = r + (int) rock;
			hovers[at] = true;
		}

		if (wet) {
			frozen[at] = freezes(at, lx, r + surface - 1, lz);

			if (!frozen[at] || !allFrozen()) {
				flood(at, surface, offset, held);
				return;
			}
		}

		ground[at] = offset;
		top[at] = r + surface;
		low[at] = lowest(held, top[at]);
		lava[at] = surface > offset && !wet || body.isStar() && offset <= PlanetTerrain.SEA_LEVEL_OFFSET;
	}

	/** A rock floating over a column near an edge that holds no ground: what of it is in cells of this face's. */
	private void rockOverNothing(int at, int lx, int lz, int held, boolean inner) {
		long rock = c <= ROCKS && giant == null ? terrain.rockOver(face, lx, lz) : GroundDensity.NO_ROCK;

		if (rock == GroundDensity.NO_ROCK || r + (int) rock <= held) {
			return;
		}

		crownLow[at] = Math.max(held, r + (int) (rock >> 32));
		crownTop[at] = r + (int) rock;
		hovers[at] = true;

		if (climate != null && inner) {
			biomes[at] = climate.surfaceBiome(face, lx, lz, (int) rock);
			tints[at] = biomeUnder(lx, lz, crownTop[at]);
		}
	}

	/** The biome at the cell under this height in a column, as the server stores it: by the point itself, not the column's ground. */
	private PlanetBiome biomeUnder(int lx, int lz, int height) {
		Rot90 toBody = face.localToBody();
		double x = lx + 0.5, y = height - 0.5, z = lz + 0.5;
		return climate.biomeAt(toBody.applyX(x, y, z), toBody.applyY(x, y, z), toBody.applyZ(x, y, z));
	}

	/** Whether a summary's top is ice on water, by it and by what it has under it (ice again, where that is water). */
	private boolean iced(BlockState state, int under) {
		return state.is(Blocks.ICE) && under == Block.getId(state) && terrain.hasSeas() && !allFrozen();
	}

	/** Whether there is no open sea anywhere on the body. */
	private boolean allFrozen() {
		return tops != null && tops.frozen();
	}

	/** Whether a sea's top, this cell, is ice: by the generator, or as the game's weather freezes it. */
	private boolean freezes(int at, int lx, int ly, int lz) {
		return tops != null && tops.iced(biomes[at]) || palette != null && tints[at] != null && palette.freezes(tints[at], realTints[at], map.originX() + lx, map.originY() + ly, map.originZ() + lz);
	}

	/** What a column of the seed's looks like: its top block as the generator makes it, and the snow that lies on it. */
	private void look(int at, int lx, int lz) {
		if (trunk[at] != 0) {
			if (palette == null) {
				paint(at, PLAIN_LOG);
			} else {
				BlockState log = FarTrees.Kind.ALL[trunk[at] - 1].log.get().defaultBlockState();
				show(at, log, log, log);
			}

			return;
		}

		if (frozen[at] && sea[at] == 0) {
			int water = palette == null ? PLAIN_WATER : tone(Blocks.WATER.defaultBlockState(), at, true);
			topTone[at] = sideTone[at] = iced(palette == null ? PLAIN_ICE : tone(Blocks.ICE.defaultBlockState(), at, true), water);
			underTone[at] = 0xFF000000 | water & 0xFFFFFF;
			topSprite[at] = sideSprite[at] = underSprite[at] = -1;
			return;
		}

		// A star's: its lava sea, and its outcrops' netherrack (Phase 7d); all lit by its lava. (The sea was in the far model's
		// gold, with no texture, until 2026-12-25: beside the real one's red it stood out.)
		if (body.isStar()) {
			boolean sea = ground[at] <= PlanetTerrain.SEA_LEVEL_OFFSET;
			glow[at] = 15;

			if (palette == null) {
				paint(at, sea ? BodyLod.STAR_LAVA : BodyLod.STAR_ROCK);
			} else {
				BlockState state = (sea ? Blocks.LAVA : Blocks.NETHERRACK).defaultBlockState();
				show(at, state, state, state);
			}

			return;
		}

		BlockState state = null, under = null;

		if (tops != null && biomes[at] != null) {
			state = lava[at] ? Blocks.LAVA.defaultBlockState() : tops.at(lx, lz, ground[at], biomes[at], steep(at), c < ROUGH);
			under = lava[at] ? state : tops.under();

			if (tints[at] == PlanetBiome.BAMBOO_JUNGLE && state != null && state.is(Blocks.GRASS_BLOCK) && bambooAt(lx, lz) > PODZOL_UNDER) {
				state = Blocks.PODZOL.defaultBlockState();
			}
		}

		if (state == null) {
			int tone = 0xFF808080;

			if (climate != null) {
				terrain.surfacePoint(face, lx, lz, ground[at], point);
				tone = BodyLod.groundColor(body, terrain, climate, point.x, point.y, point.z, ground[at]);
			}

			paint(at, tone);
			return;
		}

		under = under == null ? state : under;
		glow[at] = state.getLightEmission();
		boolean plants = false;

		for (int k = 0; planted && sea[at] == 0 && crownTop[at] == 0 && k < c * c; k++) {
			plants |= plant(at, k, RealGround.NOT_SEEN, state, lx - c / 2 + k / c, lz - c / 2 + k % c);
		}

		// (Where a plant stands no snow comes to lie.)
		if (sea[at] == 0 && crownTop[at] == 0 && !(plants && c == 1) && holdsSnow(state) && snowsAt(tints[at], lx, top[at], lz)) {
			show(at, Blocks.SNOW.defaultBlockState(), snowy(state), under);
		} else {
			show(at, state, state, under);
		}
	}

	/**
	 * What stands on one of a column's blocks, at (lx, lz) in the face's map: as a summary has it, or where nobody has looked, what may grow there by the seed.
	 *
	 * @param ground the block it is on
	 * @return whether anything drawn does
	 */
	private boolean plant(int at, int k, int standing, BlockState ground, int lx, int lz) {
		int what = standing != RealGround.NOT_SEEN ? standing : tints[at] == null ? 0 : FarPlants.at(body.seed(), face, lx, lz, tints[at], ground), high = RealGround.standingHigh(what);

		if (high == 0) {
			return false;
		}

		BlockState state = Block.stateById(RealGround.standing(what));
		int model = model(state), plant = at * PLANTS + k;

		if (model < 0) {
			return false;
		}

		plantHigh[plant] = (byte) high;
		plantModel[2 * plant] = model;
		plantModel[2 * plant + 1] = high > 1 && state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
				? model(state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER)) : model;
		plantTint[plant] = tint(state, at, lx, lz);
		return true;
	}

	/** What a floating rock by the seed looks like: on top as the ground under it (a sea's floor's sand), with the snow that lies there, and rock at its sides. */
	private void rock(int at, int lx, int lz) {
		// (Past an edge, with no ground of this face's under it: by the ground at the edge.)
		int under = ground[at] != PlanetTerrain.NO_GROUND ? ground[at] : terrain.roughOffset(face, Math.clamp(lx, -r, r - 1), Math.clamp(lz, -r, r - 1));
		BlockState above = tops == null || biomes[at] == null ? null : tops.at(lx, lz, under, biomes[at], false, c < ROUGH);
		BlockState side = above == null ? Blocks.STONE.defaultBlockState() : tops.rock();
		int cap = above != null && above == tops.under() ? 4 : 1;
		above = above == null || !above.getFluidState().isEmpty() ? side : above;
		hovering(at, holdsSnow(above) && snowsAt(tints[at], lx, crownTop[at], lz) ? Blocks.SNOW.defaultBlockState() : above, side, cap);
	}

	/** What something hovering over a column looks like: its top and its upper sides, and its sides below those and its underside (as its top, where a summary from before 2026-12-25 has air for them). */
	private void hovering(int at, BlockState above, BlockState below, int cap) {
		BlockState side = below.isAir() ? above : below;
		hoverCap[at] = cap;

		if (palette == null) {
			crownTone[at] = leafTone[at] = hoverTone[at] = 0xFF808080;
			crownSprite[at] = leafSprite[at] = hoverSprite[at] = -1;
			return;
		}

		hoverTone[at] = tone(above, at, false);
		hoverSprite[at] = sprite(above, false);

		crownTone[at] = tone(above, at, true);
		crownSprite[at] = sprite(above, true);
		leafTone[at] = tone(side, at, false);
		leafSprite[at] = sprite(side, false);
	}

	/** A column in one color, with no textures. */
	private void paint(int at, int tone) {
		topTone[at] = sideTone[at] = underTone[at] = tone;
		topSprite[at] = sideSprite[at] = underSprite[at] = -1;
	}

	/** Snow lies on nothing of ice, nor on lava. */
	private static boolean holdsSnow(BlockState state) {
		return !state.is(Blocks.ICE) && !state.is(Blocks.PACKED_ICE) && state.getFluidState().isEmpty();
	}

	/** Grass and the like with snow on it. */
	private static BlockState snowy(BlockState state) {
		return state.hasProperty(BlockStateProperties.SNOWY) ? state.setValue(BlockStateProperties.SNOWY, true) : state;
	}

	/** Ice seen from above: over dark water, which it lets through. */
	private static int iced(int ice, int water) {
		return 0xFF000000 | BodyLod.mix(BodyLod.mix(0, water & 0xFFFFFF, UNDER_ICE), ice & 0xFFFFFF, ICE_HIDES);
	}

	/** Whether a column is a crag, as the generator judges it (see {@link GroundTops#STEEP_RISE}): of the patch's own columns. */
	private boolean steep(int at) {
		return steep(ground[at], ground[at - W], ground[at + W], ground[at - 1], ground[at + 1]);
	}

	private boolean steep(int here, int west, int east, int north, int south) {
		if (here <= PlanetTerrain.SEA_LEVEL_OFFSET + 1 || west == PlanetTerrain.NO_GROUND || east == PlanetTerrain.NO_GROUND || north == PlanetTerrain.NO_GROUND
				|| south == PlanetTerrain.NO_GROUND) {
			return false;
		}

		double rise = GroundTops.STEEP_RISE * c * CRAGS[Math.min(CRAGS.length - 1, Integer.numberOfTrailingZeros(c))];
		return Math.abs(east - west) >= rise || Math.abs(south - north) >= rise;
	}

	/** Slopes are gentler measured over more blocks: how much of a crag's steepness makes one of a column of each level, so that about as much ground is bare rock at each. */
	private static final double[] CRAGS = {1, 0.8, 0.62, 0.5, 0.3};

	// ---- Trees ----

	/** Trees from the seed, on the dry ground they grow on. */
	private void plant() {
		if (c >= BROAD) {
			for (int a = -1; a <= GroundPatch.CELLS; a++) {
				for (int b = -1; b <= GroundPatch.CELLS; b++) {
					int at = at(a, b), lx = x0 + a * c + c / 2, lz = z0 + b * c + c / 2;
					double cover = canPlant(at) && ground[at] > PlanetTerrain.SEA_LEVEL_OFFSET && !(inner(a, b) && steep(at)) ? FarTrees.cover(tints[at]) : 0;

					if (cover > 0) {
						long roll = PlanetUnderground.hash(body.seed() + 0x7EE8, lx, face.ordinal(), lz);
						FarTrees.Kind kind = FarTrees.over(tints[at], PlanetUnderground.unit(roll));

						if (tints[at] == PlanetBiome.BAMBOO_JUNGLE) {
							double stalks = bambooAt(lx, lz), trees = cover * FarTrees.room(kind, stalks);
							kind = PlanetUnderground.unit(roll >>> 16) * (stalks + trees) < stalks ? FarTrees.Kind.BAMBOO : kind;
							cover = 1 - (1 - stalks) * (1 - trees);
						}

						boolean snow = inner(a, b) && snowsAt(tints[at], lx, top[at] + (int) kind.middleHigh, lz);
						wood(at, cover * (0.75 + 0.5 * ((roll >>> 8 & 0xFF) / 255.0)), kind.middleHigh, inner(a, b) ? woodsTone(leafTone(kind, at), snow) : 0);
					}
				}
			}

			return;
		}

		boolean any = canopy.grow(body.seed(), face, x0 - c, z0 - c, W * c, this), jungle = false;

		for (PlanetBiome biome : tints) {
			jungle |= biome == PlanetBiome.BAMBOO_JUNGLE;
		}

		if (jungle) {
			any = canopy.bamboo(body.seed(), face, x0 - c, z0 - c, W * c, this, any);
		}

		if (!any) {
			return;
		}

		for (int a = -1; a <= GroundPatch.CELLS; a++) {
			for (int b = -1; b <= GroundPatch.CELLS; b++) {
				int at = at(a, b), lx = x0 + a * c + c / 2, lz = z0 + b * c + c / 2;
				// (Near an edge, a crown leans out over columns with no ground of this face's: what of it is in cells of this face's is there.)
				boolean over = top[at] == PlanetTerrain.NO_GROUND;

				if (told[at] || edited[at] != 0 || hovers[at] || over && c >= MASSED) {
					continue;
				}

				int crowns = 0, first = -1, whites = 0, trunks = 0, stem = 0, floor = over ? held(lx, lz) : Math.max(top[at], sea[at]);
				long lows = 0, highs = 0;
				Arrays.fill(leafSums, 0);

				for (int k = 0; k < c * c; k++) {
					int block = ((a + 1) * c + k / c) * W * c + (b + 1) * c + k % c;

					if (canopy.high[block] > floor) {
						crowns++;
						lows += Math.max(canopy.low[block], floor);
						highs += canopy.high[block];
						whites += canopy.snowy[block] ? 1 : 0;
						first = first < 0 ? block : first;

						if (canopy.trunk[block] != 0) {
							trunks |= 1 << k;
							stem = canopy.trunk[block];
						}

						if (c >= MASSED && inner(a, b)) {
							add(leafSums, leafTone(FarTrees.Kind.ALL[canopy.kind[block]], at));
						}
					}
				}

				if (crowns == 0) {
					continue;
				}

				double share = (double) crowns / (c * c), from = (double) lows / crowns, to = (double) highs / crowns;

				if (c >= MASSED) {
					if (sea[at] == 0) {
						wood(at, share, to - top[at], inner(a, b) ? woodsTone(average(leafSums, crowns), whites * 2 > crowns) : 0);
					}

					continue;
				}

				crown(at, share, from, to);

				if (inner(a, b) && crownTop[at] != 0) {
					tints[at] = over ? biomeUnder(lx, lz, crownTop[at]) : tints[at];
					leaves(at, FarTrees.Kind.ALL[canopy.kind[first]].leaves(), whites * 2 > crowns);
				}

				if (over || stem == 0 || sea[at] != 0 || crownLow[at] <= top[at]) {
					continue;
				}

				if (c == 1) {
					trunk[at] = (byte) stem;
					top[at] = crownLow[at];
				} else if (inner(a, b)) {
					posts(at, trunks, FarTrees.Kind.ALL[stem - 1].log.get().defaultBlockState());
				}
			}
		}
	}

	private boolean canPlant(int at) {
		return top[at] != PlanetTerrain.NO_GROUND && !told[at] && edited[at] == 0 && sea[at] == 0 && !frozen[at] && !lava[at] && tints[at] != null;
	}

	/** A crown over a column up to two blocks wide, if it covers half of it. */
	private void crown(int at, double share, double from, double to) {
		int bottom = (int) Math.round(from), over = (int) Math.round(to);

		if (share >= 0.5 && over > bottom) {
			crownLow[at] = Math.max(bottom, top[at]);
			crownTop[at] = over;
		}
	}

	/** The trunks in a column wider than they are thick: the blocks they stand in, up to its crown. */
	private void posts(int at, int blocks, @Nullable BlockState log) {
		if (blocks != 0 && log != null && sea[at] == 0 && crownLow[at] > top[at]) {
			posts[at] = blocks;
			postTone[at] = palette == null ? PLAIN_LOG : tone(log, at, false);
			postSprite[at] = palette == null ? -1 : sprite(log, false);
		}
	}

	/** Trees on a wide column, this high over its ground: they raise it, and color it, by how much of it they cover. */
	private void wood(int at, double share, double high, int tone) {
		double t = Math.clamp((share - NO_WOODS) / (ALL_WOODS - NO_WOODS), 0, 1);
		int raised = (int) Math.round(high * t * t * (3 - 2 * t));
		woods[at] = Math.min(1, share);
		woodsTone[at] = tone;

		if (raised > 0) {
			top[at] += raised;
			cap[at] = raised;
		}
	}

	/** The color of trees seen from above from far off: their leaves', darker for the gaps between them, and the snow on them. */
	private int woodsTone(int leaves, boolean snowy) {
		int shaded = BodyLod.mix(0, leaves & 0xFFFFFF, LEAF_SHADE);
		return 0xFF000000 | (snowy && palette != null ? BodyLod.mix(shaded, palette.top(Blocks.SNOW_BLOCK.defaultBlockState(), PlanetBiome.byOrdinal(0)) & 0xFFFFFF, SNOWY_WOODS) : shaded);
	}

	private int leafTone(FarTrees.Kind kind, int at) {
		return palette == null ? PLAIN_LEAVES : tone(kind.leaves(), at, true);
	}

	/** What a crown looks like. */
	private void leaves(int at, BlockState leaves, boolean snow) {
		int tone = palette == null ? PLAIN_LEAVES : tone(leaves, at, true), sprite = palette == null ? -1 : sprite(leaves, true);
		// Drawn in its color alone, darker for the gaps; textured, its holes show what is under them.
		leafTone[at] = crownTone[at] = 0xFF000000 | BodyLod.mix(0, tone & 0xFFFFFF, sprite < 0 ? LEAF_SHADE : leaves.is(Blocks.BAMBOO) ? BAMBOO_SHADE : CROWN_SHADE);
		leafSprite[at] = crownSprite[at] = sprite;

		if (snow && palette != null) {
			crownTone[at] = tone(Blocks.SNOW.defaultBlockState(), at, true);
			crownSprite[at] = sprite(Blocks.SNOW.defaultBlockState(), true);
		}
	}

	@Override
	public int seaTop() {
		return terrain.hasSeas() ? r + PlanetTerrain.SEA_LEVEL_OFFSET : Integer.MIN_VALUE;
	}

	@Override
	public int footAt(int x, int z) {
		int a = Math.floorDiv(x - x0, c), b = Math.floorDiv(z - z0, c);

		int lx = x0 + a * c + c / 2, lz = z0 + b * c + c / 2, e = GroundPatch.extent(terrain);

		if (inner(a, b)) {
			int at = at(a, b);
			return top[at] == PlanetTerrain.NO_GROUND || told[at] || edited[at] != 0 || frozen[at] || lava[at] || !soil(lx, lz, ground[at]) ? PlanetTerrain.NO_GROUND
					: r + ground[at];
		}

		// (Past the patch's border, by the same columns as the next patch has them, so that a tree over it is whole.)
		if (lx < -e || lx >= e || lz < -e || lz >= e) {
			return PlanetTerrain.NO_GROUND;
		}

		int[] real = real(lx, lz);

		if (real != null && tells(real, numbers(lx, lz), lx, lz)) {
			return PlanetTerrain.NO_GROUND;
		}

		int offset = heightAt(lx, lz);
		return offset == PlanetTerrain.NO_GROUND || r + offset <= PlanetTerrain.lowestHeld(lx, lz) || !soil(lx, lz, offset) ? PlanetTerrain.NO_GROUND : r + offset;
	}

	/** Whether anything can grow in a column's ground: not on salt plains, nor the like. */
	private boolean soil(int lx, int lz, int offset) {
		if (!terrain.hasGrounds()) {
			return true;
		}

		terrain.surfacePoint(face, lx, lz, offset, point);
		return terrain.groundAt(point.x, point.y, point.z) == PlanetTerrain.Ground.PLAIN;
	}

	@Override
	public @Nullable PlanetBiome biomeAt(int x, int z, int foot) {
		int a = Math.floorDiv(x - x0, c), b = Math.floorDiv(z - z0, c);
		return inner(a, b) ? tints[at(a, b)] : biomeUnder(x0 + a * c + c / 2, z0 + b * c + c / 2, foot);
	}

	@Override
	public boolean steepAt(int x, int z, int foot) {
		int a = Math.floorDiv(x - x0, c), b = Math.floorDiv(z - z0, c);

		if (inner(a, b)) {
			return steep(at(a, b));
		}

		int lx = x0 + a * c + c / 2, lz = z0 + b * c + c / 2;
		return steep(foot - r, heightAt(lx - c, lz), heightAt(lx + c, lz), heightAt(lx, lz - c), heightAt(lx, lz + c));
	}

	@Override
	public boolean snowsAt(@Nullable PlanetBiome biome, int lx, int ly, int lz) {
		return palette != null && biome != null && palette.snows(biome, 0, map.originX() + lx, map.originY() + ly, map.originZ() + lz);
	}

	@Override
	public double bambooAt(int lx, int lz) {
		int x = map.originX() + lx, z = map.originZ() + lz;
		long chunk = ChunkPos.pack(x >> 4, z >> 4);

		if (bamboo < 0 || chunk != bambooChunk) {
			bambooChunk = chunk;
			bamboo = FarTrees.bamboo(x, z);
		}

		return bamboo;
	}

	// ---- What it looks like ----

	/** A column's look: the block its top shows, the one its sides show down to its {@link #cap}, and the one below. */
	private void show(int at, BlockState above, BlockState side, BlockState below) {
		if (palette == null) {
			paint(at, 0xFF808080);
			return;
		}

		if (above.is(Blocks.ICE)) {
			topTone[at] = sideTone[at] = iced(tone(above, at, true), tone(Blocks.WATER.defaultBlockState(), at, true));
			topSprite[at] = sideSprite[at] = -1;
		} else {
			topTone[at] = tone(above, at, true);
			topSprite[at] = sprite(above, true);
			sideTone[at] = tone(side, at, false);
			sideSprite[at] = sprite(side, false);
		}

		underTone[at] = tone(below, at, false);
		underSprite[at] = sprite(below, false);
	}

	/** The rest of a column's look: the woods on a wide one, what players have changed, and the lights on it. */
	private void finish(int at, int a, int b) {
		if (woods[at] > 0) {
			topTone[at] = 0xFF000000 | BodyLod.mix(topTone[at] & 0xFFFFFF, woodsTone[at] & 0xFFFFFF, woods[at]);

			// Raised by trees: its sides are their crowns, and below them the ground's.
			if (top[at] > r + ground[at]) {
				underTone[at] = sideTone[at];
				underSprite[at] = sideSprite[at];
				sideTone[at] = woodsTone[at];
				sideSprite[at] = -1;
			}
		}

		if (edited[at] != 0) {
			topTone[at] = edited(topTone[at], at);
			sideTone[at] = edited(sideTone[at], at);
			underTone[at] = edited(underTone[at], at);
		}

		if (told[at]) {
			int x = map.originX() + x0 + a * c, z = map.originZ() + z0 + b * c;
			glow[at] = GroundPatch.glowIn(known, x, z, c, false, chunkGlow);
			hungGlow[at] = hovers[at] ? GroundPatch.glowIn(known, x, z, c, true, chunkGlow) : 0;
		}
	}

	private int edited(int tone, int at) {
		return 0xFF000000 | BodyLod.mix(tone & 0xFFFFFF, edited[at] & 0xFFFFFF, editedShare[at]);
	}

	/** The seas' colors, blended with the seas' round them. */
	private void pour() {
		for (int at = 0; at < ALL; at++) {
			if (sea[at] != 0) {
				seaTone[at] = palette != null ? tone(Blocks.WATER.defaultBlockState(), at, true) : PLAIN_WATER;
			}
		}

		for (int a = 0; a < GroundPatch.CELLS; a++) {
			for (int b = 0; b < GroundPatch.CELLS; b++) {
				int at = at(a, b);

				if (sea[at] != 0) {
					waterTone[at] = c > WATER_BLEND ? seaTone[at] : blended(at);

					if (frozen[at]) {
						waterTone[at] = iced(palette == null ? PLAIN_ICE : tone(Blocks.ICE.defaultBlockState(), at, true), waterTone[at]);
					}
				}
			}
		}
	}

	/** A sea column's water color averaged with the sea columns' round it. */
	private int blended(int at) {
		int red = 0, green = 0, blue = 0, count = 0;

		for (int row = at - W; row <= at + W; row += W) {
			for (int next = row - 1; next <= row + 1; next++) {
				if (sea[next] != 0) {
					red += seaTone[next] >> 16 & 0xFF;
					green += seaTone[next] >> 8 & 0xFF;
					blue += seaTone[next] & 0xFF;
					count++;
				}
			}
		}

		return seaTone[at] & 0xFF000000 | red / count << 16 | green / count << 8 | blue / count;
	}

	/** A block's color in a column's biome, or in any where it has none (on a star, where nothing is tinted, or under another mod's). */
	private int tone(BlockState state, int at, boolean above) {
		return toneIn(state, (tints[at] == null ? 0 : tints[at].ordinal() + 1) | realTints[at] << 20, above, x0 + (at / W - 1) * c + c / 2, z0 + (at % W - 1) * c + c / 2);
	}

	/** A block's color at a place in a biome as a summary numbers it (see {@link RealGround#biomeOf} and {@link RealGround#realBiomeOf}). */
	private int toneIn(BlockState state, int biome, boolean above, int lx, int lz) {
		int ours = Math.max(1, RealGround.biomeOf(biome)), real = RealGround.realBiomeOf(biome);
		PlanetBiome of = PlanetBiome.byOrdinal(ours - 1);
		boolean darker = (of == PlanetBiome.SWAMP || of == PlanetBiome.MANGROVE_SWAMP) && state.is(Blocks.GRASS_BLOCK) && darkerGrass(lx, lz);
		long key = (long) Block.getId(state) << 32 | (long) real << 16 | (long) ours << 1 | (above ? 1 : 0) | (darker ? 1L << 62 : 0);
		int tone = tones.get(key);

		if (tone == 0) {
			tone = palette.tone(state, of, real, above, darker);
			tones.put(key, tone);
		}

		return tone;
	}

	/** What a plant on one of a column's blocks is tinted with. */
	private int tint(BlockState state, int at, int lx, int lz) {
		PlanetBiome of = tints[at] == null ? PlanetBiome.byOrdinal(0) : tints[at];
		boolean darker = (of == PlanetBiome.SWAMP || of == PlanetBiome.MANGROVE_SWAMP) && darkerGrass(lx, lz);
		long key = 1L << 61 | (long) Block.getId(state) << 32 | (long) realTints[at] << 16 | (long) of.ordinal() << 1 | (darker ? 1L << 62 : 0);
		int tint = tones.get(key);

		if (tint == 0) {
			tint = 0xFF000000 | palette.tint(state, of, realTints[at], darker);
			tones.put(key, tint);
		}

		return tint;
	}

	/** Which of its two greens a swamp's grass has at a place, as the game has it: by a noise at its place on the map ({@code BiomeSpecialEffects.GrassColorModifier.SWAMP}). */
	@SuppressWarnings("deprecation")
	private boolean darkerGrass(int lx, int lz) {
		return Biome.BIOME_INFO_NOISE.get((map.originX() + lx) * 0.0225, (map.originZ() + lz) * 0.0225) < -0.1;
	}

	/** A plant's model, as the palette numbers them (kept with the textures, under numbers no texture has). */
	private int model(BlockState state) {
		long key = -1L - Block.getId(state);
		int model = sprites.getOrDefault(key, Integer.MIN_VALUE);

		if (model == Integer.MIN_VALUE) {
			model = palette.plant(state);
			sprites.put(key, model);
		}

		return model;
	}

	private int sprite(BlockState state, boolean above) {
		long key = (long) Block.getId(state) << 1 | (above ? 1 : 0);
		int sprite = sprites.getOrDefault(key, Integer.MIN_VALUE);

		if (sprite == Integer.MIN_VALUE) {
			sprite = palette.sprite(state, above);
			sprites.put(key, sprite);
		}

		return sprite;
	}
}
