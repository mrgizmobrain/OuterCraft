package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import org.jspecify.annotations.Nullable;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;

/**
 * What is inside a planet, as pure math in the body's own coordinates: caves, ores and patches of
 * other stone. Being worked out in body space, a cave or an ore vein that reaches a cube edge carries
 * on into the neighboring face exactly where it should.
 *
 * <p>Depth is measured as a share of the way from the surface down to the core, so every planet has
 * the same layers whatever its size: coal near the top, diamonds just above the core. (The game's own
 * ore placement uses fixed heights meant for its one world, which would leave small planets with no
 * diamonds and the bottoms of big ones with nothing else.)
 *
 * <p>Some types of planet are richer than others ({@link #chance}): scorched worlds, hardest to live
 * on, have the most metal, and ancient debris; deserts more gold and iron.
 */
public final class PlanetUnderground {
	/** Large open caverns: noise above this is open. */
	private static final double CHEESE_THRESHOLD = 0.34;
	private static final double CHEESE_SCALE = 44;
	/** Winding tunnels: where two noises are both near zero. */
	private static final double TUNNEL_WIDTH = 0.055;
	private static final double TUNNEL_SCALE = 36;

	/** Ores sit in a grid of cubes this many blocks across, at most one blob per cube. */
	private static final int ORE_CELL = 5;
	/** Patches of granite, gravel and the like, in a coarser grid. */
	private static final int PATCH_CELL = 11;

	public enum Ore {
		COAL(0.02, 0.6, 0.11, 1.35, 1.75),
		COPPER(0.05, 0.5, 0.07, 1.3, 1.7),
		IRON(0.1, 0.9, 0.09, 1.1, 1.5),
		LAPIS(0.4, 0.85, 0.016, 0.95, 1.25),
		GOLD(0.5, 1.0, 0.026, 1.0, 1.35),
		REDSTONE(0.6, 1.0, 0.032, 1.1, 1.45),
		DIAMOND(0.8, 1.0, 0.014, 0.8, 1.1),
		/** Only on scorched worlds and in gas giants' cores (see {@link #chance}). */
		ANCIENT_DEBRIS(0.75, 1.0, 0, 0.7, 1.05);

		/** Shallowest and deepest share of the way down to the core where it is found. */
		final double from, to;
		/** Chance that one ore cube holds a blob of it, within that range. */
		final double chance;
		/** Blob radius range in blocks. */
		final double minRadius, maxRadius;

		Ore(double from, double to, double chance, double minRadius, double maxRadius) {
			this.from = from;
			this.to = to;
			this.chance = chance;
			this.minRadius = minRadius;
			this.maxRadius = maxRadius;
		}
	}

	/** Other kinds of stone and earth found in patches. */
	public enum Patch {
		DIRT(0.0, 0.25),
		GRAVEL(0.0, 0.6),
		GRANITE(0.05, 0.55),
		DIORITE(0.05, 0.55),
		ANDESITE(0.05, 0.55),
		TUFF(0.5, 1.0);

		final double from, to;

		Patch(double from, double to) {
			this.from = from;
			this.to = to;
		}
	}

	private static final Map<BodySpec, PlanetUnderground> CACHE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	/** On a scorched world (rich in metal) iron, gold and copper are this many times as common; and this is its chance of ancient debris. */
	static final double SCORCHED_METALS = 2, SCORCHED_DEBRIS = 0.008;
	/** On a desert world gold is this many times as common, and iron the second. */
	static final double DESERT_GOLD = 2, DESERT_IRON = 1.5;
	/** In a gas giant's rocky core iron and gold are this many times as common, diamonds the second; and this is its chance of ancient debris. */
	static final double GIANT_METALS = 2, GIANT_DIAMONDS = 3, GIANT_DEBRIS = 0.03;

	private final BodySpec body;
	private final Noise3 cheese, tunnelA, tunnelB, cavern, pillar;
	private final long oreSeed, patchSeed;
	/** Each ore's chance on this body, by {@link Ore#ordinal}. */
	private final double[] chances;
	/** Whether its caves are full of water up to the sea's level: an ocean world's (see {@link #fill}). */
	private final boolean flooded;

	/** What fills a cave cell. */
	public enum Fill {
		AIR,
		WATER,
		LAVA
	}

	public static PlanetUnderground of(BodySpec body) {
		return CACHE.computeIfAbsent(body, PlanetUnderground::new);
	}

	PlanetUnderground(BodySpec body) {
		this.body = body;
		PlanetTraits world = body.kind() == BodySpec.Kind.PLANET ? PlanetTraits.of(body) : null;
		this.flooded = world != null && world.oceanWorld();
		this.chances = new double[Ore.values().length];

		for (Ore ore : Ore.values()) {
			chances[ore.ordinal()] = chance(ore, world);
		}

		this.cheese = new Noise3(body.seed() ^ 0x0C4E_E5E0L);
		this.tunnelA = new Noise3(body.seed() ^ 0x7A11_0A0AL);
		this.tunnelB = new Noise3(body.seed() ^ 0x7A11_0B0BL);
		this.cavern = new Noise3(body.seed() ^ 0xDEE9_CA7EL);
		this.pillar = new Noise3(body.seed() ^ 0x9111_A125L);
		this.oreSeed = body.seed() ^ 0x0BE5_0BE5L;
		this.patchSeed = body.seed() ^ 0x9A7C_4E50L;
	}

	/**
	 * The deepest the layers are stretched to, in blocks: about as deep as the game's own world. Deeper
	 * than this (on big planets in big worlds) the bottom layer carries on to the core, so diamonds are
	 * never more than this far down.
	 */
	private static final int DEEPEST_LAYERS = 160;

	/**
	 * Deeper than this many blocks below the ground, a planet is plain rock: no caves, ores or patches,
	 * down to the core. Only big planets in big worlds go this deep (no 1x planet does, nor Cradle at
	 * the default 1.5x), and nobody digs that far; plain rock lets the game keep a whole sub-chunk of it
	 * as one value instead of 4096 blocks, which is what makes 10x worlds fit in memory.
	 */
	public static final int PLAIN_BELOW = 200;

	/** How large the deep caverns' shapes are, and how much of the noise opens one. */
	static final double CAVERN_SCALE = 110, CAVERN_THRESHOLD = 0.12;
	/** Over this many blocks below {@link #PLAIN_BELOW} the deep caverns fade in, so the layer above is not holed. */
	static final int CAVERN_FADE = 24;
	/** The pillars' noise: read by direction from the center, at this radius and scale, standing where it is above this. */
	static final double PILLAR_RADIUS = 256, PILLAR_SCALE = 9, PILLAR_THRESHOLD = 0.55;

	/**
	 * Whether a cell this deep (blocks below the top of its column's ground) is open in a deep cavern: the
	 * huge caverns of a big planet's deep layers, below {@link #PLAIN_BELOW}, fading in over
	 * {@link #CAVERN_FADE}; except where a pillar stands through it, a column pointing at the center.
	 */
	public boolean isCavern(int bx, int by, int bz, int depth) {
		if (depth <= PLAIN_BELOW) {
			return false;
		}

		double x = bx + 0.5, y = by + 0.5, z = bz + 0.5;
		double fade = Math.min(1, (depth - PLAIN_BELOW) / (double) CAVERN_FADE);
		double n = cavernNoise(x, y, z);

		if (n <= CAVERN_THRESHOLD + (1 - fade) * 0.5) {
			return false;
		}

		double far = Math.sqrt(x * x + y * y + z * z), k = PILLAR_RADIUS / Math.max(1, far) / PILLAR_SCALE;
		return pillar.sample(x * k, y * k, z * k) <= PILLAR_THRESHOLD;
	}

	/**
	 * Whether no deep cavern can come into a box of cells (body coordinates), so the box can be filled as
	 * plain rock in one go: exactly so, as the caverns' noise in the box is filled in from the points of
	 * its lattice round it (see {@link #cavernNoise}), and so is never above the highest of them.
	 */
	public boolean noCavernIn(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
		for (int i = Math.floorDiv(minX, LATTICE); i <= Math.floorDiv(maxX, LATTICE) + 1; i++) {
			for (int j = Math.floorDiv(minY, LATTICE); j <= Math.floorDiv(maxY, LATTICE) + 1; j++) {
				for (int k = Math.floorDiv(minZ, LATTICE); k <= Math.floorDiv(maxZ, LATTICE) + 1; k++) {
					if (cavernAt(i, j, k) > CAVERN_THRESHOLD) {
						return false;
					}
				}
			}
		}

		return true;
	}

	/**
	 * The caverns' noise is smooth (its shapes over a hundred blocks across), so it is worked out only
	 * every this many blocks, on a lattice, and filled in between: most of the time making a big
	 * planet's deep chunks went into it.
	 */
	static final int LATTICE = 4;
	/**
	 * Each thread making chunks keeps the points of the lattice it worked out lately, for any body (and
	 * forgets them when there are too many), and the eight round the last cell it filled in (the next
	 * cell is mostly in the same one).
	 */
	private static final class Lattice {
		final Long2DoubleOpenHashMap points = new Long2DoubleOpenHashMap(1 << 12);
		final double[] corners = new double[8];
		@Nullable PlanetUnderground body;
		int i = Integer.MIN_VALUE, j, k;
		/** The body whose points were last kept: points are kept by a body number's low 16 bits, so another with the same ones starts afresh. */
		int number = -1;

		Long2DoubleOpenHashMap pointsOf(int bodyNumber) {
			if (bodyNumber != number && (bodyNumber & 0xFFFF) == (number & 0xFFFF)) {
				points.clear();
			}

			number = bodyNumber;
			return points;
		}
	}

	private static final ThreadLocal<Lattice> LATTICE_POINTS = ThreadLocal.withInitial(Lattice::new);
	private static final int MOST_POINTS = 1 << 15;

	/** The caverns' noise at a point of its lattice (see {@link #LATTICE}). */
	private double cavernAt(int i, int j, int k) {
		return cavernAt(LATTICE_POINTS.get().pointsOf(body.number()), i, j, k);
	}

	private double cavernAt(Long2DoubleOpenHashMap points, int i, int j, int k) {
		long key = (long) (body.number() & 0xFFFF) << 48 | (long) (i & 0xFFFF) << 32 | (long) (j & 0xFFFF) << 16 | k & 0xFFFF;
		double n = points.getOrDefault(key, Double.NaN);

		if (Double.isNaN(n)) {
			if (points.size() >= MOST_POINTS) {
				points.clear();
			}

			n = cavern.fbm(i * LATTICE / CAVERN_SCALE, j * LATTICE / CAVERN_SCALE * 1.5, k * LATTICE / CAVERN_SCALE, 2);
			points.put(key, n);
		}

		return n;
	}

	/** The caverns' noise at a point (body coordinates), filled in from the eight points of its lattice round it. */
	double cavernNoise(double x, double y, double z) {
		double fx = x / LATTICE, fy = y / LATTICE, fz = z / LATTICE;
		int i = (int) Math.floor(fx), j = (int) Math.floor(fy), k = (int) Math.floor(fz);
		double tx = fx - i, ty = fy - j, tz = fz - k;
		Lattice lattice = LATTICE_POINTS.get();
		double[] c = lattice.corners;

		if (lattice.body != this || lattice.i != i || lattice.j != j || lattice.k != k) {
			Long2DoubleOpenHashMap points = lattice.pointsOf(body.number());

			for (int n = 0; n < 8; n++) {
				c[n] = cavernAt(points, i + (n & 1), j + (n >> 1 & 1), k + (n >> 2));
			}

			lattice.body = this;
			lattice.i = i;
			lattice.j = j;
			lattice.k = k;
		}

		double x00 = lerp(tx, c[0], c[1]), x10 = lerp(tx, c[2], c[3]), x01 = lerp(tx, c[4], c[5]), x11 = lerp(tx, c[6], c[7]);
		return lerp(tz, lerp(ty, x00, x10), lerp(ty, x01, x11));
	}

	private static double lerp(double t, double a, double b) {
		return a + t * (b - a);
	}

	/**
	 * Share of the way from the nominal surface (0) down to the top of the core, or {@link #DEEPEST_LAYERS}
	 * blocks if that is nearer (1), of a cell {@code ly} above the center.
	 */
	public double depthShare(int ly) {
		int r = body.halfWidth(), core = body.coreHalfWidth();
		return Math.max(0, Math.min(1, (r - (ly + 0.5)) / Math.min(r - core, DEEPEST_LAYERS)));
	}

	/**
	 * Whether a solid cell is hollowed out as part of a cave.
	 *
	 * @param bx body cell coordinates
	 * @param depth blocks below the top of the ground at this column (0 = the top block)
	 * @param ly the cell's height above the center on its own face
	 * @param underWater whether the column is covered by a lake, whose bed must stay sealed (except on a
	 *     world whose caves are flooded anyway, where caves may open into the sea floor)
	 */
	public boolean isCave(int bx, int by, int bz, int depth, int ly, boolean underWater) {
		// Keep lake beds watertight. (Caves may run on into the hollow core, as anywhere else.)
		if (underWater && depth < 8 && !flooded) {
			return false;
		}

		double x = bx + 0.5, y = by + 0.5, z = bz + 0.5;
		double allowed = cornerShare(x, y, z);

		if (allowed <= 0) {
			return false;
		}

		// Big caverns stay well underground; tunnels may come up to the surface as cave mouths.
		if (depth >= 10 && cheese.fbm(x / CHEESE_SCALE, y / CHEESE_SCALE * 1.4, z / CHEESE_SCALE, 2) > CHEESE_THRESHOLD + (1 - allowed) * CORNER_CHEESE) {
			return true;
		}

		double width = TUNNEL_WIDTH * allowed;
		double a = tunnelA.sample(x / TUNNEL_SCALE, y / TUNNEL_SCALE, z / TUNNEL_SCALE);

		if (Math.abs(a) < width) {
			double b = tunnelB.sample(x / TUNNEL_SCALE, y / TUNNEL_SCALE, z / TUNNEL_SCALE);
			return a * a + b * b < width * width;
		}

		return false;
	}

	/**
	 * Near a corner of the cube, where three faces meet, a cave running along their boundaries was all but
	 * impossible to get through (each step another "down"; found on 2026-12-02): within {@link #CORNER_CLEAR}
	 * blocks of the line from the middle out to a corner there are none, and they fade in over
	 * {@link #CORNER_FADE} more. Along the boundary between two faces, within {@link #ALONG_CLEAR} to
	 * {@link #ALONG_FADE} blocks of it, they are thinned too, the more the nearer a corner (out to
	 * {@link #NEAR_CORNER} blocks from that line), so few caves run along a boundary into a corner.
	 */
	static final double CORNER_CLEAR = 4, CORNER_FADE = 10, ALONG_CLEAR = 1, ALONG_FADE = 4, NEAR_CORNER = 40;
	/** Where caves are thinned, how much more of the caverns' noise it takes to open one. */
	private static final double CORNER_CHEESE = 0.5;

	/**
	 * How much of the usual caves a point (body coordinates) may have, 0 to 1, by how near it is to the
	 * boundaries between faces near a corner (see {@link #CORNER_CLEAR}).
	 */
	static double cornerShare(double x, double y, double z) {
		double ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z);
		// Out along the three axes, largest first: its own face's, then the nearest boundary's, then the other's.
		double high = Math.max(ax, Math.max(ay, az)), low = Math.min(ax, Math.min(ay, az)), middle = ax + ay + az - high - low;
		// How far from the corner's line (where all three are equal), and from the nearest boundary (where the two largest are).
		double fromCorner = high - low, fromBoundary = high - middle;
		double corner = smooth((fromCorner - CORNER_CLEAR) / CORNER_FADE);
		double along = smooth((fromBoundary - ALONG_CLEAR) / (ALONG_FADE - ALONG_CLEAR));
		double near = 1 - smooth((fromCorner - CORNER_CLEAR - CORNER_FADE) / NEAR_CORNER);
		return corner * (1 - near * (1 - along));
	}

	private static double smooth(double t) {
		double c = Math.max(0, Math.min(1, t));
		return c * c * (3 - 2 * c);
	}

	/**
	 * What fills a cave cell this high (its height above the center on its own face): air. (The deepest
	 * caves were lava until 6d, when the core was hollowed: they run on into it now, and lava there would
	 * pour in.) But an ocean world's seas soak through its rock, so its caves are water all the way down,
	 * up to the sea's level, and its hollow core with them; only inside its islands is there air, above
	 * that.
	 */
	public Fill fill(int ly) {
		if (isFlooded(ly)) {
			return Fill.WATER;
		}

		return Fill.AIR;
	}

	/** Whether caves (and the hollow core) this high are under an ocean world's water. */
	public boolean isFlooded(int ly) {
		return flooded && ly < body.halfWidth() + PlanetTerrain.SEA_LEVEL_OFFSET;
	}

	/** Whether this body's caves are flooded up to the sea's level (see {@link #fill}). */
	public boolean flooded() {
		return flooded;
	}

	/**
	 * The chance one ore cube holds a blob of an ore, within its range of depths, on a planet (null for
	 * moons): as {@link Ore#chance}, but the richer in metal a world is ({@link PlanetTraits#metals}), the
	 * more iron, gold and copper it has, and past Cradle's richness ancient debris deep down (a scorched
	 * world, whose iron core is a big share of it, twice the metals and all the debris); a dry world more
	 * gold and iron; and a gas giant (whose rocky core is of metal, see {@link GiantClouds#RICH_LAYER})
	 * twice the iron and gold, three times the diamonds, and ancient debris. Elsewhere there is no ancient
	 * debris.
	 */
	static double chance(Ore ore, dev.outercraft.universe.@Nullable PlanetType type) {
		return chance(ore, type == null ? null : type.traits());
	}

	/** {@link #chance(Ore, PlanetType)} on a world, by its traits. */
	static double chance(Ore ore, @Nullable PlanetTraits world) {
		if (world == null) {
			return ore.chance;
		}

		if (world.giant()) {
			// A giant's rocky core, as a real one's of metal (see GiantClouds#RICH_LAYER).
			return switch (ore) {
				case IRON, GOLD -> ore.chance * GIANT_METALS;
				case DIAMOND -> ore.chance * GIANT_DIAMONDS;
				case ANCIENT_DEBRIS -> GIANT_DEBRIS;
				default -> ore.chance;
			};
		}

		// Dry, rusty worlds: gold washed together where water once ran, iron that reddens the ground.
		double metals = world.metals(), dry = world.dryness();
		return switch (ore) {
			case IRON -> ore.chance * metals * (1 + (DESERT_IRON - 1) * dry);
			case GOLD -> ore.chance * metals * (1 + (DESERT_GOLD - 1) * dry);
			case COPPER -> ore.chance * metals;
			case ANCIENT_DEBRIS -> metals > 1 ? SCORCHED_DEBRIS * Math.min(1, (metals - 1) / (SCORCHED_METALS - 1)) : ore.chance;
			default -> ore.chance;
		};
	}

	/** The ore at a body cell, or null. */
	public Ore oreAt(int bx, int by, int bz, double depthShare) {
		int cx = Math.floorDiv(bx, ORE_CELL), cy = Math.floorDiv(by, ORE_CELL), cz = Math.floorDiv(bz, ORE_CELL);
		long h = hash(oreSeed, cx, cy, cz);
		double roll = unit(h);
		Ore found = null;

		for (Ore ore : Ore.values()) {
			if (depthShare < ore.from || depthShare > ore.to) {
				continue;
			}

			double chance = chances[ore.ordinal()];

			if (roll < chance) {
				found = ore;
				break;
			}

			roll -= chance;
		}

		if (found == null) {
			return null;
		}

		// The blob's center and size, kept wholly inside its cube so that cubes never need to look at each other.
		double radius = found.minRadius + (found.maxRadius - found.minRadius) * unit(h * 31 + 7);
		double room = ORE_CELL - 2 * radius;
		double ox = cx * ORE_CELL + radius + room * unit(h * 37 + 1);
		double oy = cy * ORE_CELL + radius + room * unit(h * 41 + 2);
		double oz = cz * ORE_CELL + radius + room * unit(h * 43 + 3);
		double dx = bx + 0.5 - ox, dy = by + 0.5 - oy, dz = bz + 0.5 - oz;
		return dx * dx + dy * dy + dz * dz <= radius * radius ? found : null;
	}

	/** The kind of patch at a body cell, or null. */
	public Patch patchAt(int bx, int by, int bz, double depthShare) {
		int cx = Math.floorDiv(bx, PATCH_CELL), cy = Math.floorDiv(by, PATCH_CELL), cz = Math.floorDiv(bz, PATCH_CELL);
		long h = hash(patchSeed, cx, cy, cz);

		// Most cubes have no patch.
		if (unit(h) > 0.32) {
			return null;
		}

		Patch[] kinds = Patch.values();
		Patch patch = kinds[(int) (unit(h * 53 + 5) * kinds.length) % kinds.length];

		if (depthShare < patch.from || depthShare > patch.to) {
			return null;
		}

		double radius = 2.0 + 2.3 * unit(h * 59 + 6);
		double room = PATCH_CELL - 2 * radius;
		double ox = cx * PATCH_CELL + radius + room * unit(h * 61 + 7);
		double oy = cy * PATCH_CELL + radius + room * unit(h * 67 + 8);
		double oz = cz * PATCH_CELL + radius + room * unit(h * 71 + 9);
		// Squashed a little so patches are not perfect balls.
		double dx = bx + 0.5 - ox, dy = (by + 0.5 - oy) * 1.4, dz = bz + 0.5 - oz;
		return dx * dx + dy * dy + dz * dz <= radius * radius ? patch : null;
	}

	/** A well-mixed 64-bit hash of a seed and a cell. */
	public static long hash(long seed, int x, int y, int z) {
		long h = seed ^ (x * 0x9E3779B97F4A7C15L) ^ (y * 0xC2B2AE3D27D4EB4FL) ^ (z * 0x165667B19E3779F9L);
		h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
		h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
		return h ^ (h >>> 31);
	}

	/** A number in [0, 1) from a hash. */
	public static double unit(long h) {
		h = (h ^ (h >>> 33)) * 0xFF51AFD7ED558CCDL;
		h ^= h >>> 33;
		return (h >>> 11) * 0x1.0p-53;
	}
}
