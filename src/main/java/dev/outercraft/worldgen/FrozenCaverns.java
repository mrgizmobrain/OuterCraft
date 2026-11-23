package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;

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
 * <p>The layer's shape is read in the direction of each cell from the center, but a face's block
 * columns do not point straight out from it, so what is over a cell is found by asking about the cell
 * over it: floors, ceilings and hanging vines always line up with the blocks.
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
	static final int ROOF = 14;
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
	/** How far above and below the layer's middle anything of a cavern reaches, with room to spare. */
	private static final double REACH_DOWN = DOWN_BASE + DOWN_VARIES + 2, REACH_UP = UP_BASE + UP_VARIES + 2;

	private static final int SOLID = 0, AIR = 1, LAKE_WATER = 2;

	private static final Map<BodySpec, FrozenCaverns> CACHE = new ConcurrentHashMap<>();

	private final int r;
	private final double middle, presenceScale, shapeScale;
	private final Noise3 presence, up, down;

	public static FrozenCaverns of(BodySpec body) {
		return CACHE.computeIfAbsent(body, FrozenCaverns::new);
	}

	FrozenCaverns(BodySpec body) {
		this.r = body.halfWidth();
		this.middle = Math.clamp(DEPTH_SHARE * (r - body.coreHalfWidth()), SHALLOWEST, DEEPEST);
		double size = Math.sqrt(body.scale());
		this.presenceScale = PRESENCE_SCALE * size;
		this.shapeScale = SHAPE_SCALE * size;
		this.presence = new Noise3(body.seed() ^ 0xCA7E_2A11L);
		this.up = new Noise3(body.seed() ^ 0xCE11_1A6EL);
		this.down = new Noise3(body.seed() ^ 0xF100_2D1BL);
	}

	/** The layer's middle, in blocks below the nominal surface. */
	public double middle() {
		return middle;
	}

	/** The highest and lowest cells (height above the center on a face) that can be part of the layer. */
	public int highestCell() {
		return (int) Math.ceil(r - middle + REACH_UP);
	}

	public int lowestCell() {
		return (int) Math.floor(r - middle - REACH_DOWN);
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
		return depth < middle - REACH_UP || depth > middle + REACH_DOWN;
	}

	/** Whether a cell (its middle in body coordinates) is rock, open air or lake. */
	private int fill(double px, double py, double pz, int ly, int groundDepth) {
		double depth = r - (ly + 0.5);

		if (depth < middle - REACH_UP || depth > middle + REACH_DOWN || groundDepth < ROOF) {
			return SOLID;
		}

		// Its direction from the center, on the cube's surface: where the layer's shape is read.
		double k = r / CubeFace.height(px, py, pz), sx = px * k, sy = py * k, sz = pz * k;
		double where = smoothstep(FROM, FULL, presence.fbm(sx / presenceScale, sy / presenceScale, sz / presenceScale, 2));

		if (where <= 0) {
			return SOLID;
		}

		double ceiling = middle - where * Math.max(0, UP_BASE + UP_VARIES * up.fbm(sx / shapeScale, sy / shapeScale, sz / shapeScale, 2));
		double floor = middle + where * Math.max(0, DOWN_BASE + DOWN_VARIES * down.fbm(sx / shapeScale, sy / shapeScale, sz / shapeScale, 2));

		// Too low to stand in: rock.
		if (floor - ceiling < 2 || depth <= ceiling || depth >= floor) {
			return SOLID;
		}

		return depth > middle + LAKE ? LAKE_WATER : AIR;
	}

	/** Whether a point (body coordinates) is in the layer where caverns may be, for the cave biome there. */
	public boolean isCavernZone(double px, double py, double pz) {
		double height = CubeFace.height(px, py, pz), depth = r - height;

		if (depth < middle - REACH_UP || depth > middle + REACH_DOWN) {
			return false;
		}

		double k = r / height;
		return presence.fbm(px * k / presenceScale, py * k / presenceScale, pz * k / presenceScale, 2) > FROM;
	}

	private static double smoothstep(double from, double to, double x) {
		double t = Math.max(0, Math.min(1, (x - from) / (to - from)));
		return t * t * (3 - 2 * t);
	}
}
