package dev.outercraft.worldgen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentPieces;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;

/**
 * The game's own ocean monuments, sunk in a frozen world's buried sea (see {@link FrozenCaverns}).
 * Each face is cut into cells {@link #CELL} blocks across, and a cell holds a monument where the sea
 * under its whole footprint is deep enough, all of it inside the face's own wedge of the planet at that
 * depth (what is past it is the neighboring faces'). The building is the game's, made as it makes it;
 * only its height is the buried sea's: the game builds a monument's base at a fixed height (39) with
 * its water up to the world's sea level (63, here the planets' surface), so a mixin takes the base from
 * {@link #BASE} while one is made here (or reloaded), and others keep its water to the buried sea's line.
 *
 * <p>Ocean worlds have them in their open seas the same way ({@link #oceanSite}, in smaller cells, at most
 * one a face), at the game's own height, where the sea floor under the whole footprint is deep: the game's own placement, spread over
 * the world and wanting deep ocean all round, almost never finds one fitting a face.
 */
public final class BuriedMonuments {
	/** Each face is looked over in cells this many blocks across, for at most one monument each. */
	static final int CELL = 192;
	/** Half a monument's footprint (it is 58 blocks across), and room kept round it. */
	static final int HALF = 29, MARGIN = 6;
	/** Its base is this many cells under the water's top cell; the game's: base 39, roof 61, water to 62. */
	public static final int BASE_UNDER_WATER = 23;
	/** The water over a monument's base reaches this high above it (the game's sea level, 63, less its base, 39). */
	public static final int WATER_OVER_BASE = 24;
	/** Its pillars reach down to the floor; the face's wedge must hold this far below the base too. */
	private static final int FOUNDATION = 2;
	/**
	 * The sea under its footprint must be at least this deep (from the water's line to the floor) at
	 * {@link #DEEP_SHARE} of the points checked, and the sea proper everywhere.
	 */
	static final double DEEP = 26, DEEP_SHARE = 0.8, SEA = 0.5;
	/** The chance a cell with room for one has a monument, and how many places in it are tried. */
	static final double CHANCE = 0.8;
	private static final int TRIES = 4;
	/** How many points across the footprint are checked for depth, each way. */
	private static final int SAMPLES = 5;

	/** The game's height for a monument's base, and on an ocean world the chance a cell has one where there is room. */
	public static final int GAME_BASE = 39;
	static final double OCEAN_CHANCE = 0.6;
	/**
	 * An ocean world's faces are looked over in cells this many blocks across, edge to edge from the
	 * face's middle (so four meet there): a monument must lie within the face's wedge at its depth, on a
	 * small ocean world less than 90 blocks from the middle, where cells as big as {@link #CELL} would
	 * leave room for only one, in the middle cell.
	 */
	static final int OCEAN_CELL = 96;
	/**
	 * On an ocean world (whose land is in archipelagos, so that few places so big have none) the footprint
	 * must be under water at least {@link #OCEAN_SHALLOWEST} deep everywhere, and the floor no higher than
	 * the monument's base at {@link #OCEAN_DEEP_SHARE} of the points checked, nor more than
	 * {@link #OCEAN_FLOOR_OVER_BASE} over it under its middle.
	 */
	static final int OCEAN_FLOOR_OVER_BASE = 6, OCEAN_SHALLOWEST = 3;
	static final double OCEAN_DEEP_SHARE = 0.6;

	/** Ocean worlds' sites, by body, face and cell, once worked out (the sea floor is costly to sample). */
	private static final Map<String, Optional<Site>> OCEAN_SITES = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	/** While a monument is made here or reloaded: the height its base goes at, in place of the game's 39. */
	public static final ThreadLocal<Integer> BASE = new ThreadLocal<>();

	private BuriedMonuments() {
	}

	/** A monument's place on a face: its middle (face-local x and z) and its base (height above the center). */
	public record Site(int x, int z, int baseCell) {
	}

	/** The cell of an ocean world's face holding a face-local position, along one axis (see {@link #OCEAN_CELL}): cells 0 and -1 meet at the face's middle. */
	public static int oceanCellOf(int local) {
		return Math.floorDiv(local, OCEAN_CELL);
	}

	/** The cell of a face holding a face-local position, along one axis: cell 0 is round the face's middle. */
	public static int cellOf(int local) {
		return Math.floorDiv(local + CELL / 2, CELL);
	}

	/**
	 * The monument in a cell of a face of a frozen world, or null where there is none. A face's wedge
	 * narrows with depth, so down at the buried sea a monument fits only so far out from the face's
	 * middle: on most worlds only in the middle cell.
	 */
	public static @Nullable Site site(BodySpec body, CubeFace face, int cellX, int cellZ) {
		long h = PlanetUnderground.hash(body.seed() ^ 0x0CEA_5011L, cellX, face.ordinal(), cellZ);
		FrozenCaverns caverns = FrozenCaverns.of(body);
		// The middle of the face with the sea's basin always has one (see FrozenCaverns#basinFace).
		boolean basin = face == caverns.basinFace() && cellX == 0 && cellZ == 0;

		if (!basin && PlanetUnderground.unit(h) >= CHANCE) {
			return null;
		}

		int base = caverns.topWaterCell() - BASE_UNDER_WATER;
		// Inside the face's own wedge (at height ly a face holds what is less than ly out from its middle) down to its foundations.
		int limit = base - FOUNDATION - HALF - 1;
		// Its footprint stays in its own cell, so no two meet.
		int free = Math.min(CELL / 2 - HALF - MARGIN, limit);

		if (limit < 0) {
			return null;
		}

		// First the cell's middle, then places round it.
		for (int t = 0; t <= TRIES; t++) {
			int x = cellX * CELL + (t == 0 ? 0 : (int) Math.round((2 * PlanetUnderground.unit(h * 3 + 1 + 17L * t) - 1) * free));
			int z = cellZ * CELL + (t == 0 ? 0 : (int) Math.round((2 * PlanetUnderground.unit(h * 5 + 2 + 31L * t) - 1) * free));

			if (Math.max(Math.abs(x), Math.abs(z)) <= limit && deepUnder(body, face, caverns, x, z)) {
				return new Site(x, z, base);
			}
		}

		return null;
	}

	/**
	 * The monument in a cell of a face of an ocean world, or null where there is none: its base at the
	 * game's height (so its water reaches the sea's top), its middle as far out from the face's middle as
	 * the face's wedge holds it down to its foundations, over deep sea floor.
	 */
	public static @Nullable Site oceanSite(BodySpec body, CubeFace face, int cellX, int cellZ) {
		int[] chosen = OCEAN_FACES.computeIfAbsent(body.seed() + "/" + body.halfWidth() + "/" + face.ordinal(), k -> chooseOceanCell(body, face)).orElse(null);
		return chosen != null && chosen[0] == cellX && chosen[1] == cellZ ? oceanCellSite(body, face, cellX, cellZ) : null;
	}

	/** Each face of an ocean world's one cell with a monument (asked for on 2026-12-01: in big worlds there were far too many), if any. */
	private static final Map<String, Optional<int[]>> OCEAN_FACES = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	/**
	 * The one cell of a face of an ocean world that has its monument, at most one a face (six a world): the
	 * face's cells tried in an order of the world's own, the first with a place for one.
	 */
	private static Optional<int[]> chooseOceanCell(BodySpec body, CubeFace face) {
		int r = body.halfWidth(), first = oceanCellOf(-r), last = oceanCellOf(r - 1);
		List<int[]> cells = new ArrayList<>();

		for (int cx = first; cx <= last; cx++) {
			for (int cz = first; cz <= last; cz++) {
				cells.add(new int[] {cx, cz});
			}
		}

		cells.sort(Comparator.comparingLong(c -> PlanetUnderground.hash(body.seed() ^ 0x0CEA_0FACEL, c[0], face.ordinal(), c[1])));

		for (int[] cell : cells) {
			if (oceanCellSite(body, face, cell[0], cell[1]) != null) {
				return Optional.of(cell);
			}
		}

		return Optional.empty();
	}

	private static @Nullable Site oceanCellSite(BodySpec body, CubeFace face, int cellX, int cellZ) {
		String key = body.seed() + "/" + body.halfWidth() + "/" + face.ordinal() + "/" + cellX + "/" + cellZ;
		return OCEAN_SITES.computeIfAbsent(key, k -> Optional.ofNullable(findOceanSite(body, face, cellX, cellZ))).orElse(null);
	}

	private static @Nullable Site findOceanSite(BodySpec body, CubeFace face, int cellX, int cellZ) {
		long h = PlanetUnderground.hash(body.seed() ^ 0x0CEA_5012L, cellX, face.ordinal(), cellZ);

		if (PlanetUnderground.unit(h) >= OCEAN_CHANCE) {
			return null;
		}

		int r = body.halfWidth();
		// Height above the center: the plot's ground (SURFACE_Y) is r above it.
		int base = r - (PlotLayout.SURFACE_Y - GAME_BASE);
		int limit = base - FOUNDATION - HALF - 1;
		int free = OCEAN_CELL / 2 - HALF - MARGIN;

		if (limit < 0) {
			return null;
		}

		PlanetTerrain terrain = PlanetTerrain.of(body);

		for (int t = 0; t <= TRIES; t++) {
			// First the cell's middle, then places round it, its footprint kept in the cell.
			int x = cellX * OCEAN_CELL + OCEAN_CELL / 2 + (t == 0 ? 0 : (int) Math.round((2 * PlanetUnderground.unit(h * 3 + 1 + 17L * t) - 1) * free));
			int z = cellZ * OCEAN_CELL + OCEAN_CELL / 2 + (t == 0 ? 0 : (int) Math.round((2 * PlanetUnderground.unit(h * 5 + 2 + 31L * t) - 1) * free));

			if (Math.max(Math.abs(x), Math.abs(z)) <= limit && deepFloorUnder(terrain, face, x, z, base - r)) {
				return new Site(x, z, base);
			}
		}

		return null;
	}

	/** Whether the sea over a monument's footprint round a face-local middle is deep enough, and its floor deep under its base enough (relative to the nominal surface). */
	private static boolean deepFloorUnder(PlanetTerrain terrain, CubeFace face, int x, int z, int baseOffset) {
		int reach = HALF + MARGIN, deep = 0;

		for (int i = 0; i < SAMPLES; i++) {
			for (int j = 0; j < SAMPLES; j++) {
				int lx = (int) Math.round(x - reach + 2.0 * reach * i / (SAMPLES - 1)), lz = (int) Math.round(z - reach + 2.0 * reach * j / (SAMPLES - 1));
				int ground = terrain.groundOffset(face, lx, lz);

				if (ground == PlanetTerrain.NO_GROUND || ground > PlanetTerrain.SEA_LEVEL_OFFSET - OCEAN_SHALLOWEST) {
					return false;
				}

				deep += ground <= baseOffset ? 1 : 0;
			}
		}

		return deep >= OCEAN_DEEP_SHARE * SAMPLES * SAMPLES && terrain.groundOffset(face, x, z) <= baseOffset + OCEAN_FLOOR_OVER_BASE;
	}

	/** Whether the buried sea under a monument's footprint round a face-local middle is sea everywhere and deep nearly everywhere. */
	private static boolean deepUnder(BodySpec body, CubeFace face, FrozenCaverns caverns, int x, int z) {
		int r = body.halfWidth(), reach = HALF + MARGIN, deep = 0;
		Vector3d p = new Vector3d();

		for (int i = 0; i < SAMPLES; i++) {
			for (int j = 0; j < SAMPLES; j++) {
				double lx = x - reach + 2.0 * reach * i / (SAMPLES - 1), lz = z - reach + 2.0 * reach * j / (SAMPLES - 1);
				face.localToBody().apply(p.set(lx, r, lz), p);

				if (caverns.seaAt(p.x, p.y, p.z) < SEA) {
					return false;
				}

				deep += caverns.seaDepthAt(p.x, p.y, p.z) >= DEEP ? 1 : 0;
			}
		}

		return deep >= DEEP_SHARE * SAMPLES * SAMPLES;
	}

	/**
	 * Makes a monument as the game does (the same random draws, so it is made the same again when
	 * reloaded), with its base at a block height.
	 */
	public static StructurePiece build(RandomSource random, int west, int north, Direction orientation, int baseY) {
		BASE.set(baseY);

		try {
			return new OceanMonumentPieces.MonumentBuilding(random, west, north, orientation);
		} finally {
			BASE.remove();
		}
	}

	/** The height a monument's base goes at: the one set while it is made here, else the game's own. */
	public static int baseY(int game) {
		Integer base = BASE.get();
		return base == null ? game : base;
	}

	/**
	 * The sea level a monument at a place builds its water to: on a frozen world, the buried sea's
	 * (one above its water's top cell), else null.
	 */
	public static @Nullable Integer seaLevel(int blockX, int blockZ) {
		Frame frame = Universe.layout().groundFrameAt(blockX + 0.5, blockZ + 0.5);

		if (frame == null || !frame.isFace() || !PlanetTraits.is(frame.body(), PlanetTraits::frozen)) {
			return null;
		}

		return frame.transform().originY() + FrozenCaverns.of(frame.body()).topWaterCell() + 1;
	}
}
