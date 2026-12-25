package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;

/**
 * The warm caverns under a frozen world's crust, as pure math in the body's own coordinates, so they
 * run on over cube edges like everything else underground.
 *
 * <p>They are one wide layer at a fixed depth below the nominal surface: open over about half the
 * planet, between walls and pillars of rock, from a few blocks to over twenty high. Whatever is open
 * below the layer's water line is lake. Wherever the ground above is low (under a valley or the frozen
 * sea) the roof stays at least {@link #ROOF} blocks thick, so nothing drains in from above and the
 * cold stays out.
 *
 * <p>Where a slower noise of its own is high, the layer opens into the buried sea whether or not caverns
 * are there: its floor drops about {@link #SEA_DEPTH} blocks below the caverns' water line and its
 * ceiling rises, leaving a wide space of air over the water, with islands where a third noise lifts the
 * floor clear of it. Nothing of the layer comes closer to the core than {@link #CORE_SHELL} blocks.
 *
 * <p>The layer's shape is read in the direction of each cell from the center, but a face's block
 * columns do not point straight out from it, so what is over a cell is found by asking about the cell
 * over it: floors, ceilings and hanging vines always line up with the blocks.
 *
 * <p>A hollow world's caverns (Phase 8f, {@link dev.outercraft.universe.PlanetTraits.Feature#HOLLOW}) are the same layer grown
 * {@link #HOLLOW_GROW} times taller and open nearly everywhere, under a crust about {@link #HOLLOW_CRUST} blocks thick.
 */
public final class FrozenCaverns {
	/** What a cell of the cavern layer is. */
	public enum Cell {
		/** Open air in a cavern. */
		OPEN,
		/** Open air with floor under it: where plants grow. */
		ON_FLOOR,
		/** A cavern lake. */
		WATER,
		/** Rock with open air over it: grass or moss. */
		FLOOR,
		/** Rock with lake over it. */
		LAKE_BED,
		/** Rock with open air under it: where lights and vines hang. */
		CEILING
	}

	/** The roof over any cavern is at least this many blocks thick, measured down from the ground over it. */
	public static final int ROOF = 14;
	/** How high over the layer's middle the ceiling reaches, and how far below it the floor dips: a base and how much it varies. */
	private static final double UP_BASE = 11, UP_VARIES = 9, DOWN_BASE = 4, DOWN_VARIES = 7;
	/** Below this far under the layer's middle, open space is lake. */
	private static final double LAKE = 3.5;
	/** Where caverns are, by a slow noise: none below the first value, full height from the second. */
	private static final double FROM = -0.2, FULL = 0.06;
	/** How far apart caverns and their pillars are, and how fast their ceilings and floors change, in blocks at 1x. */
	private static final double PRESENCE_SCALE = 70, SHAPE_SCALE = 34;
	/** The layer's middle, below the nominal surface: this share of the way to the core, within the given range of blocks. */
	private static final double DEPTH_SHARE = 0.4;
	private static final int SHALLOWEST = 24, DEEPEST = 48;
	/** The buried sea, by a slow noise of its own: none below the first value, all of it from the second. */
	private static final double SEA_FROM = 0.1, SEA_FULL = 0.28;
	/** How far apart the buried seas are, and the islands in them, in blocks at 1x. */
	private static final double SEA_SCALE = 200, ISLAND_SCALE = 45;
	/** How much deeper than a cavern's floor the sea's floor drops, and how much higher its ceiling reaches. */
	static final double SEA_DEPTH = 32, SEA_ROOM = 8;
	/** Islands rise where their noise is over the first value, and stand clear of the water from the second, by up to {@link #ISLAND_LIFT}. */
	private static final double ISLAND_FROM = 0.2, ISLAND_FULL = 0.4, ISLAND_LIFT = 6;
	/** Nothing of the layer comes closer to the core than this. */
	static final int CORE_SHELL = 12;
	/**
	 * Round the middle of one face ({@link #basinFace}) the sea is always open, deep and clear of
	 * islands out to the first distance (in blocks along the surface), fading by the second: there is
	 * always a monument there (see {@link BuriedMonuments}).
	 */
	private static final double BASIN_FULL = 60, BASIN_EDGE = 100;

	/** A hollow world's caverns: how many times taller, where they are by the slow noise, and about how thick the crust over them. */
	static final double HOLLOW_GROW = 2.5, HOLLOW_FROM = -0.55, HOLLOW_FULL = -0.25, HOLLOW_CRUST = 20;
	/** A hollow world's layer is never deeper than this share of the way to the core. */
	private static final double HOLLOW_DEPTH_SHARE = 0.55;

	private static final int SOLID = 0, AIR = 1, LAKE_WATER = 2;

	private record Key(BodySpec body, boolean hollow) {
	}

	private static final Map<Key, FrozenCaverns> CACHE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private final boolean hollow;
	/**
	 * {@link #UP_BASE} and the rest, grown on a hollow world; and how far above and below the layer's middle anything of a
	 * cavern reaches, with room to spare.
	 */
	private final double upBase, upVaries, downBase, downVaries, reachUp, reachDown, from, full;

	private final int r;
	private final double middle, presenceScale, shapeScale, seaScale, islandScale, deepest;
	private final Noise3 presence, up, down, seas, islands;
	private final CubeFace basinFace;
	/** The middle of {@link #basinFace} on the cube's surface (body coordinates). */
	private final double basinX, basinY, basinZ;

	/** A body's caverns: grown, if it is a hollow world. */
	public static FrozenCaverns of(BodySpec body) {
		return of(body, PlanetTraits.is(body, world -> world.has(PlanetTraits.Feature.HOLLOW)));
	}

	public static FrozenCaverns of(BodySpec body, boolean hollow) {
		return CACHE.computeIfAbsent(new Key(body, hollow), key -> new FrozenCaverns(key.body(), key.hollow()));
	}

	FrozenCaverns(BodySpec body) {
		this(body, false);
	}

	FrozenCaverns(BodySpec body, boolean hollow) {
		this.r = body.halfWidth();
		this.hollow = hollow;
		double grow = hollow ? HOLLOW_GROW : 1;
		this.upBase = UP_BASE * grow;
		this.upVaries = UP_VARIES * grow;
		this.downBase = DOWN_BASE * grow;
		this.downVaries = DOWN_VARIES * grow;
		this.reachUp = upBase + upVaries + SEA_ROOM + 2;
		this.reachDown = downBase + downVaries + SEA_DEPTH + 2;
		this.from = hollow ? HOLLOW_FROM : FROM;
		this.full = hollow ? HOLLOW_FULL : FULL;
		this.middle = hollow ? Math.min(HOLLOW_CRUST + upBase + 0.6 * upVaries, HOLLOW_DEPTH_SHARE * (r - body.coreHalfWidth()))
				: Math.clamp(DEPTH_SHARE * (r - body.coreHalfWidth()), SHALLOWEST, DEEPEST);
		this.deepest = r - body.coreHalfWidth() - CORE_SHELL;
		double size = Math.sqrt(body.scale());
		this.presenceScale = PRESENCE_SCALE * size;
		this.shapeScale = SHAPE_SCALE * size;
		this.seaScale = SEA_SCALE * size;
		this.islandScale = ISLAND_SCALE * size;
		this.presence = new Noise3(body.seed() ^ 0xCA7E_2A11L);
		this.up = new Noise3(body.seed() ^ 0xCE11_1A6EL);
		this.down = new Noise3(body.seed() ^ 0xF100_2D1BL);
		this.seas = new Noise3(body.seed() ^ 0x5EA5_B0D1L);
		this.islands = new Noise3(body.seed() ^ 0x15_1A2DL);
		this.basinFace = CubeFace.ALL[(int) Math.floorMod(PlanetUnderground.hash(body.seed() ^ 0xBA51_7L, 0, 0, 0), (long) CubeFace.ALL.length)];
		Vector3d middle = basinFace.localToBody().apply(new Vector3d(0.5, r, 0.5), new Vector3d());
		this.basinX = middle.x;
		this.basinY = middle.y;
		this.basinZ = middle.z;
	}

	/** Whether these are a hollow world's caverns, grown. */
	public boolean hollow() {
		return hollow;
	}

	/** The face round whose middle the buried sea always has a deep basin with a monument in it. */
	public CubeFace basinFace() {
		return basinFace;
	}

	/** How much of the basin there is at a point on the cube's surface, 0 to 1. */
	private double basinAt(double sx, double sy, double sz) {
		double dx = sx - basinX, dy = sy - basinY, dz = sz - basinZ;
		return 1 - smoothstep(BASIN_FULL, BASIN_EDGE, Math.sqrt(dx * dx + dy * dy + dz * dz));
	}

	/**
	 * The highest cell of water in the layer (its height above the center on a face): the water line
	 * of every lake and of the buried sea, the same all round the planet.
	 */
	public int topWaterCell() {
		return (int) Math.ceil(r - middle - LAKE - 0.5) - 1;
	}

	/**
	 * How much of the buried sea there is in a direction from the center (a point on the cube's
	 * surface), 0 to 1: none, the shores, all of it.
	 */
	public double seaAt(double sx, double sy, double sz) {
		return Math.max(basinAt(sx, sy, sz), smoothstep(SEA_FROM, SEA_FULL, seas.fbm(sx / seaScale, sy / seaScale, sz / seaScale, 2)));
	}

	/** As {@link #seaAt}, for any point (body coordinates), read in its direction from the center. */
	public double seaToward(double px, double py, double pz) {
		double k = r / Math.max(CubeFace.height(px, py, pz), 1e-9);
		return seaAt(px * k, py * k, pz * k);
	}

	/**
	 * How deep the water is under a direction from the center (a point on the cube's surface): from the
	 * water line down to the floor of the layer, or 0 where it is no deeper than a lake or is rock.
	 */
	public double seaDepthAt(double sx, double sy, double sz) {
		double sea = seaAt(sx, sy, sz);
		return sea <= 0 ? 0 : Math.max(0, floor(sx, sy, sz, sea, sea) - (middle + LAKE));
	}

	/**
	 * The depth (below the nominal surface) of the layer's floor in a direction from the center: a
	 * cavern's, dipping below the middle by the shape noise, then the sea's, far below that but for its
	 * islands; never closer to the core than {@link #CORE_SHELL}.
	 */
	private double floor(double sx, double sy, double sz, double where, double sea) {
		double floor = middle + where * Math.max(0, downBase + downVaries * down.fbm(sx / shapeScale, sy / shapeScale, sz / shapeScale, 2));

		if (sea > 0) {
			double island = smoothstep(ISLAND_FROM, ISLAND_FULL, islands.fbm(sx / islandScale, sy / islandScale, sz / islandScale, 2)) * (1 - basinAt(sx, sy, sz));
			floor += sea * ((1 - island) * SEA_DEPTH - island * ISLAND_LIFT);
		}

		return Math.min(floor, deepest);
	}

	/** The layer's middle, in blocks below the nominal surface. */
	public double middle() {
		return middle;
	}

	/**
	 * How far below the nominal surface the warmth of the depths reaches up to: the highest any
	 * cavern's ceiling can be, and never less than a roof's thickness. Above it is the frozen crust.
	 */
	public double warmBelow() {
		return Math.max(ROOF, middle - (upBase + upVaries + SEA_ROOM));
	}

	/** The highest and lowest cells (height above the center on a face) that can be part of the layer. */
	public int highestCell() {
		return (int) Math.ceil(r - middle + reachUp);
	}

	public int lowestCell() {
		return (int) Math.floor(r - middle - reachDown);
	}

	/**
	 * What a cell is, if it is part of a cavern.
	 *
	 * @param px the cell's middle, body coordinates
	 * @param ux the way up its column (its face's outward direction), body coordinates
	 * @param ly its height above the center on its own face
	 * @param groundDepth how far below the top of the ground over it the cell is (0 = the top block)
	 * @return null for plain rock
	 */
	public @Nullable Cell at(double px, double py, double pz, int ux, int uy, int uz, int ly, int groundDepth) {
		if (outside(ly + 1) && outside(ly - 1)) {
			return null;
		}

		int self = fill(px, py, pz, ly, groundDepth);

		if (self == LAKE_WATER) {
			return Cell.WATER;
		}

		if (self == AIR) {
			return fill(px - ux, py - uy, pz - uz, ly - 1, groundDepth + 1) == SOLID ? Cell.ON_FLOOR : Cell.OPEN;
		}

		int above = fill(px + ux, py + uy, pz + uz, ly + 1, groundDepth - 1);

		if (above != SOLID) {
			return above == AIR ? Cell.FLOOR : Cell.LAKE_BED;
		}

		return fill(px - ux, py - uy, pz - uz, ly - 1, groundDepth + 1) == AIR ? Cell.CEILING : null;
	}

	/**
	 * How many cells straight up a column from this one (not counting it) are open air, up to
	 * {@code most}; {@code most} if all of them are.
	 */
	public int openAbove(double px, double py, double pz, int ux, int uy, int uz, int ly, int groundDepth, int most) {
		for (int i = 1; i <= most; i++) {
			if (fill(px + i * ux, py + i * uy, pz + i * uz, ly + i, groundDepth - i) != AIR) {
				return i - 1;
			}
		}

		return most;
	}

	/** How many cells straight down a column from this one (not counting it) are open air, up to {@code most}. */
	public int openBelow(double px, double py, double pz, int ux, int uy, int uz, int ly, int groundDepth, int most) {
		for (int i = 1; i <= most; i++) {
			if (fill(px - i * ux, py - i * uy, pz - i * uz, ly - i, groundDepth + i) != AIR) {
				return i - 1;
			}
		}

		return most;
	}

	private boolean outside(int ly) {
		double depth = r - (ly + 0.5);
		return depth < middle - reachUp || depth > Math.min(middle + reachDown, deepest);
	}

	/** Whether a cell (its middle in body coordinates) is rock, open air or lake. */
	private int fill(double px, double py, double pz, int ly, int groundDepth) {
		double depth = r - (ly + 0.5);

		if (depth < middle - reachUp || depth > Math.min(middle + reachDown, deepest) || groundDepth < ROOF) {
			return SOLID;
		}

		// Its direction from the center, on the cube's surface: where the layer's shape is read.
		double k = r / CubeFace.height(px, py, pz), sx = px * k, sy = py * k, sz = pz * k;
		double sea = seaAt(sx, sy, sz);
		double where = Math.max(sea, smoothstep(from, full, presence.fbm(sx / presenceScale, sy / presenceScale, sz / presenceScale, 2)));

		if (where <= 0) {
			return SOLID;
		}

		double ceiling = middle - where * Math.max(0, upBase + upVaries * up.fbm(sx / shapeScale, sy / shapeScale, sz / shapeScale, 2)) - sea * SEA_ROOM;
		double floor = floor(sx, sy, sz, where, sea);

		// Too low to stand in: rock.
		if (floor - ceiling < 2 || depth <= ceiling || depth >= floor) {
			return SOLID;
		}

		return depth > middle + LAKE ? LAKE_WATER : AIR;
	}

	/** Whether a point (body coordinates) is in the layer where caverns may be, for the cave biome there. */
	public boolean isCavernZone(double px, double py, double pz) {
		double height = CubeFace.height(px, py, pz), depth = r - height;

		if (depth < middle - reachUp || depth > Math.min(middle + reachDown, deepest)) {
			return false;
		}

		double k = r / height;
		return presence.fbm(px * k / presenceScale, py * k / presenceScale, pz * k / presenceScale, 2) > from || seaAt(px * k, py * k, pz * k) > 0;
	}

	/** Whether a point (body coordinates) is in the layer over the buried sea proper (past its shores), for the warm ocean biome there. */
	public boolean isSeaZone(double px, double py, double pz) {
		double height = CubeFace.height(px, py, pz), depth = r - height;

		if (depth < middle - reachUp || depth > Math.min(middle + reachDown, deepest)) {
			return false;
		}

		double k = r / height;
		return seaAt(px * k, py * k, pz * k) > 0.5;
	}

	private static double smoothstep(double from, double to, double x) {
		double t = Math.max(0, Math.min(1, (x - from) / (to - from)));
		return t * t * (3 - 2 * t);
	}
}
