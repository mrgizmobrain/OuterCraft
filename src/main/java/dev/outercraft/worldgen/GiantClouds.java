package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;

/**
 * What a gas giant is made of, as pure math in the body's own coordinates, from the outside in:
 *
 * <ul>
 * <li>a deck of big, thick cloud (powder snow, which anything without leather boots sinks through)
 * just under the giant's own drawn clouds: clumps with lumpy undersides and billowing tops, and clear sky
 * between them to drop through;
 * <li>under the deck, past a clear layer of air that the highest islands thin out into, a deep open
 * sky where solid ground is as rare as caves are in rock: scattered
 * islands of denser stuff floating in it, in bands by depth as a real giant's cloud layers are
 * (ammonia ice; then the tan, brown and orange of its belts; then water ice; then dark rock above the
 * heat below);
 * <li>a sea of lava, standing for the ocean of liquid metal deep in a real giant, over
 * <li>a small rocky core round the indestructible one, its outer layer rich in metal.
 * </ul>
 *
 * <p>The bands blend into each other where they meet ({@link #bandAt}), and the deep islands put roots
 * down through the lava sea to the core ({@link #isRoot}). The islands hold ore by their band, and the
 * deep ones over the lava now and then ancient debris ({@link #islandOre}); the core's outer layer has
 * veins of raw iron and gold ({@link #metalAt}), round caves of lava.
 *
 * <p>Heights are measured the cube's way, as a face's local y: the deck, the sea and the core are
 * shells the shape of the cube, the same on every face.
 */
public final class GiantClouds {
	/** The deck's base (but for the lumps hanging under it) and the highest its billows reach, in blocks above the nominal surface. */
	public static final int BASE = -10, TOP = 16;
	/** How far above the nominal surface the giant's drawn clouds lie: just over the deck's highest billows. */
	public static final double DRAWN_CLOUDS = TOP + 6;
	/** How big clumps of the deck and its billows are, in blocks (noise scales). */
	private static final double CLUMPS = 40, BILLOWS = 10;
	/** How much more cloud the deck's base has than its middle, and how fast it thins toward the top. */
	private static final double BASE_COVER = 0.15, THINNING = 1.3, BILLOWING = 0.35;
	/** How big islands are, and their rough edges, in blocks (noise scales); and how high the noise must reach for one. */
	private static final double ISLANDS = 28, ROUGH = 9, ROUGHNESS = 0.35, ISLAND = 0.39;
	/** The deck's underside hangs down in lumps, by up to this many blocks below its base where its clumps are thickest. */
	public static final int SAG = 4;
	/** Under the lowest lumps, this many blocks of clear air before the highest islands; over this many more below that, islands thin out toward it. */
	public static final int GAP = 5, FADE = 8;
	/** How fast the lumps die away below the base (in noise, over {@link #SAG}), and how lumpy they are, by a finer noise of this size in blocks. */
	private static final double SAG_FALLOFF = 0.9, LUMPINESS = 0.3, LUMPS = 4;
	/** How much harder an island finds it to form at the top of the fade (in noise), and how speckled its top edge is there. */
	private static final double FADE_STRENGTH = 0.35, FADE_SPECKLE = 0.08;
	/** The rocky core reaches this share of the way from the indestructible core up to the surface; the lava sea is this deep on it. */
	private static final double ROCKY_SHARE = 0.2;
	private static final int LAVA_DEPTH = 8;

	/** What a cell of a gas giant is, above its rocky core. */
	public enum Cell {
		/** Open sky, under the deck or above it. */
		SKY,
		/** The deck's cloud. */
		CLOUD,
		/** An island floating under the deck. */
		ISLAND,
		/** The sea over the rocky core. */
		LAVA
	}

	/** The bands islands come in, top to bottom. */
	public enum Band {
		/** Just under the deck: white, as a real giant's ammonia ice. */
		AMMONIA,
		/** Its belts: tan, brown, orange and cream. */
		BELTS,
		/** Water ice. */
		WATER_ICE,
		/** Over the heat of the sea: dark rock. */
		DEEP
	}

	private static final Map<BodySpec, GiantClouds> CACHE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private final Noise3 clumps, billows, islands, rough;
	private final int r, rockTop, seaTop, rootTop;
	private final long seed;

	public static GiantClouds of(BodySpec body) {
		return CACHE.computeIfAbsent(body, GiantClouds::new);
	}

	GiantClouds(BodySpec body) {
		this.clumps = new Noise3(body.seed() ^ 0x5C4E_E5EBL);
		this.billows = new Noise3(body.seed() ^ 0x5C4E_E5E5L);
		this.islands = new Noise3(body.seed() ^ 0x15_7A_4D5L);
		this.rough = new Noise3(body.seed() ^ 0x2_0C6EL);
		this.seed = body.seed();
		int core = body.coreHalfWidth();
		this.r = body.halfWidth();
		this.rockTop = core + (int) Math.round(ROCKY_SHARE * (r - core));
		this.seaTop = rockTop + LAVA_DEPTH;
		this.rootTop = (int) Math.round(r + BASE - 0.5 - ROOTS_FROM * (r + BASE - seaTop));
	}

	/** Cells (height above the center on a face) below this are the rocky core. */
	public int rockTop() {
		return rockTop;
	}

	/** Cells below this, down to the rocky core, are the lava sea. */
	public int seaTop() {
		return seaTop;
	}

	/** The deck's base: its lowest cell but for the lumps hanging under it (by up to {@link #SAG}). */
	public int deckBase() {
		return r + BASE;
	}

	/** The lowest cell a lump hanging under the deck can have. */
	public int deckFloor() {
		return r + BASE - SAG;
	}

	/** One above the highest cell an island can have: a clear layer of air ({@link #GAP}) under the deck's lowest lumps. */
	public int islandTop() {
		return deckFloor() - GAP;
	}

	/** One above the highest cell of the deck. */
	public int deckTop() {
		return r + TOP;
	}

	/**
	 * For the far model: how high the deck's top stands above the nominal surface in the direction of a point
	 * (body coordinates), as thick as its clumps are at its base there (rounded billows over thick clumps); or
	 * {@link Integer#MIN_VALUE} where it has a gap (clear sky down through it).
	 */
	public int deckTopAt(double x, double y, double z) {
		double ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z), m = Math.max(ax, Math.max(ay, az));

		if (m == 0) {
			return TOP;
		}

		// The point on the deck's base in that direction (the cube's way, as heights are measured).
		double k = (r + BASE + 0.5) / m, bx = x * k, by = y * k, bz = z * k;
		double thick = clumps.sample(bx / CLUMPS, by / CLUMPS, bz / CLUMPS) + BILLOWING * billows.sample(bx / BILLOWS, by / BILLOWS, bz / BILLOWS) + BASE_COVER;

		if (thick <= 0) {
			return Integer.MIN_VALUE;
		}

		// Where isCloud stops (for the base's noise): thick = THINNING t^2.
		double t = Math.min(1, Math.sqrt(thick / THINNING));
		return (int) Math.round(BASE + t * (TOP - BASE));
	}

	/**
	 * What the cell with this middle (body coordinates) is, at this height (a face's local y), from the
	 * rocky core's top up; below that, rock.
	 */
	public Cell at(double x, double y, double z, int ly) {
		if (ly < seaTop) {
			return isRoot(x, y, z, ly) ? Cell.ISLAND : Cell.LAVA;
		}

		if (ly < r + BASE - SAG) {
			// Under the roots' top, all rock is roots: nothing floats loose just over the lava.
			return (ly < rootTop ? isRoot(x, y, z, ly) : isIsland(x, y, z, ly)) ? Cell.ISLAND : Cell.SKY;
		}

		if (ly < r + BASE) {
			return hangsDown(x, y, z, ly) ? Cell.CLOUD : Cell.SKY;
		}

		if (ly < r + TOP) {
			return isCloud(x, y, z, ly) ? Cell.CLOUD : Cell.SKY;
		}

		return Cell.SKY;
	}

	/**
	 * Whether the deck has cloud here: where its clumps are thick enough for the height, so each clump
	 * has a rounded top, thick ones billowing high; their undersides hang in lumps ({@link #hangsDown}).
	 */
	boolean isCloud(double x, double y, double z, int ly) {
		double t = (ly - (r + BASE) + 0.5) / (TOP - BASE);
		return clumps.sample(x / CLUMPS, y / CLUMPS, z / CLUMPS) + BILLOWING * billows.sample(x / BILLOWS, y / BILLOWS, z / BILLOWS) + BASE_COVER - THINNING * t * t > 0;
	}

	/**
	 * Whether a lump of the deck hangs down to here, under its base: under cloud at the base, as far as
	 * the clump is thick there, lumpy by a finer noise. Read up the cell's column at the base, so a lump
	 * is cloud all the way up to the deck and never floats loose under it.
	 */
	boolean hangsDown(double x, double y, double z, int ly) {
		double ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z), base = r + BASE + 0.5, bx = x, by = y, bz = z;

		if (ax >= ay && ax >= az) {
			bx = Math.copySign(base, x);
		} else if (ay >= az) {
			by = Math.copySign(base, y);
		} else {
			bz = Math.copySign(base, z);
		}

		double thick = clumps.sample(bx / CLUMPS, by / CLUMPS, bz / CLUMPS) + BILLOWING * billows.sample(bx / BILLOWS, by / BILLOWS, bz / BILLOWS) + BASE_COVER;

		if (thick <= 0) {
			return false;
		}

		double below = (r + BASE - ly - 0.5) / SAG;
		return thick + LUMPINESS * rough.sample(bx / LUMPS, by / LUMPS, bz / LUMPS) > SAG_FALLOFF * below;
	}

	/**
	 * Whether an island floats here, under the deck: none in the clear air under its lowest lumps
	 * ({@link #islandTop}), and over the {@link #FADE} blocks below that fewer and smaller toward it, their
	 * tops ragged, so the white ice thins out into the air.
	 */
	boolean isIsland(double x, double y, double z, int ly) {
		int top = islandTop(), fadeFrom = top - FADE;

		if (ly >= top) {
			return false;
		}

		double needed = ISLAND;

		if (ly >= fadeFrom) {
			double f = (ly - fadeFrom + 0.5) / FADE;
			needed += FADE_STRENGTH * f * f + FADE_SPECKLE * f * (2 * PlanetUnderground.unit(PlanetUnderground.hash(seed ^ 0xFADEL, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z))) - 1);
		}

		return islands.sample(x / ISLANDS, y / ISLANDS, z / ISLANDS) + ROUGHNESS * rough.sample(x / ROUGH, y / ROUGH, z / ROUGH) > needed;
	}

	/**
	 * Whether a cell is part of the roots the deep band's islands put down through the lava sea to the
	 * core: below {@link #ROOTS_FROM} of the way down the sky, wherever an island stands at that height,
	 * its rock carries on straight down, a little narrower at first and flaring out at the core, so the
	 * dark rock over the lava joins the core under it. A root only ever widens on the way down, so each
	 * reaches the core whole.
	 */
	boolean isRoot(double x, double y, double z, int ly) {
		if (ly >= rootTop || ly < rockTop) {
			return false;
		}

		// The island's shape at the roots' top height straight up the cell's column (along its face's up,
		// the way things fall there, not out from the center).
		double ax = Math.abs(x), ay = Math.abs(y), az = Math.abs(z), top = rootTop + 0.5, px = x, py = y, pz = z;

		if (ax >= ay && ax >= az) {
			px = Math.copySign(top, x);
		} else if (ay >= az) {
			py = Math.copySign(top, y);
		} else {
			pz = Math.copySign(top, z);
		}

		double shape = islands.sample(px / ISLANDS, py / ISLANDS, pz / ISLANDS) + ROUGHNESS * rough.sample(px / ROUGH, py / ROUGH, pz / ROUGH);
		double down = (rootTop - ly) / (double) (rootTop - rockTop);
		return shape > ISLAND + ROOT_NARROWING - (ROOT_NARROWING + ROOT_FLARE) * down;
	}

	/** The deep islands' roots start this share of the way down the sky. */
	static final double ROOTS_FROM = 0.88;
	/** How much narrower than its island a root starts, and how much wider it flares at the core (in noise). */
	private static final double ROOT_NARROWING = 0.05, ROOT_FLARE = 0.1;

	/** Which band an island at this height is in, taken sharply (see {@link #bandAt} for how they blend). */
	public Band band(int ly) {
		return band(skyShare(ly));
	}

	private static Band band(double share) {
		return share < 0.3 ? Band.AMMONIA : share < 0.6 ? Band.BELTS : share < 0.8 ? Band.WATER_ICE : Band.DEEP;
	}

	/** How far either way of where two bands meet they blend, as a share of the sky's depth. */
	static final double BAND_BLEND = 0.07;

	/**
	 * The band an island's cell (body coordinates) is in: as {@link #band(int)}, but where two bands meet
	 * each cell is one or the other, the nearer it is to the other the likelier that one, in small clumps
	 * and single blocks, so the bands blend into each other.
	 */
	public Band bandAt(int ly, int bx, int by, int bz) {
		double speckle = 2 * PlanetUnderground.unit(PlanetUnderground.hash(seed ^ 0xB1E_ADL, bx, by, bz)) - 1;
		double clumps = rough.sample(bx / BLEND_CLUMPS, by / BLEND_CLUMPS, bz / BLEND_CLUMPS);
		return band(skyShare(ly) + BAND_BLEND * Math.clamp(0.5 * speckle + 0.7 * clumps, -1, 1));
	}

	/** How big the blend's clumps are, in blocks. */
	private static final double BLEND_CLUMPS = 3;

	/** How far down the open sky a height is, as a share: 0 at the deck's base, 1 at the lava sea. */
	public double skyShare(int ly) {
		return (r + BASE - 0.5 - ly) / (double) (r + BASE - seaTop);
	}

	/** What an island's cell holds in place of its band's own stuff, now and then. */
	public enum IslandOre {
		COPPER,
		GOLD,
		REDSTONE,
		LAPIS,
		DIAMOND,
		GILDED_BLACKSTONE,
		/** Netherite's ore, only in the deep islands over the lava, now and then. */
		ANCIENT_DEBRIS
	}

	/** In the belts, the chance a clump of two blocks across is copper, gold or redstone ore. */
	static final double BELT_COPPER = 0.025, BELT_GOLD = 0.012, BELT_REDSTONE = 0.012;
	/** In the blue ice, the chance a clump is lapis or diamond ore (a giant's carbon squeezed hard). */
	static final double ICE_LAPIS = 0.012, ICE_DIAMOND = 0.008;
	/** In the deep islands, the chance a clump is gilded blackstone, and a single block ancient debris. */
	static final double DEEP_GILDED = 0.03, DEEP_DEBRIS = 0.002;

	/**
	 * The ore in an island's cell (body coordinates) of a band, or null for the band's own stuff: none in
	 * the white ice under the deck; copper, gold and redstone in the belts; lapis and diamonds in the
	 * blue ice; gilded blackstone and, now and then, ancient debris over the lava.
	 */
	public @Nullable IslandOre islandOre(Band band, int bx, int by, int bz) {
		if (band == Band.DEEP && PlanetUnderground.unit(PlanetUnderground.hash(seed ^ 0xDEB_715L, bx, by, bz)) < DEEP_DEBRIS) {
			return IslandOre.ANCIENT_DEBRIS;
		}

		double roll = PlanetUnderground.unit(PlanetUnderground.hash(seed ^ 0x15_10_0E5L, bx >> 1, by >> 1, bz >> 1));
		return switch (band) {
			case AMMONIA -> null;
			case BELTS -> roll < BELT_COPPER ? IslandOre.COPPER : roll < BELT_COPPER + BELT_GOLD ? IslandOre.GOLD
					: roll < BELT_COPPER + BELT_GOLD + BELT_REDSTONE ? IslandOre.REDSTONE : null;
			case WATER_ICE -> roll < ICE_LAPIS ? IslandOre.LAPIS : roll < ICE_LAPIS + ICE_DIAMOND ? IslandOre.DIAMOND : null;
			case DEEP -> roll < DEEP_GILDED ? IslandOre.GILDED_BLACKSTONE : null;
		};
	}

	/**
	 * The outer layer of the rocky core, this many cells deep under the lava sea, is rich, as a real
	 * giant's metal core: veins of raw iron and gold ({@link #metalAt}) and ore as deep in any planet,
	 * more of it ({@link PlanetUnderground#chance}). Below it the core is plain rock.
	 */
	public static final int RICH_LAYER = 24;
	/** The rich layer's ore is the ore found this share of the way down any planet: iron, lapis, gold, redstone, diamonds and ancient debris. */
	public static final double CORE_SHARE = 0.85;

	/** Raw metal in the core's veins. */
	public enum Metal {
		RAW_IRON,
		RAW_GOLD
	}

	/** Veins of raw metal: in a grid of cubes this many blocks across, the chance of one in a cube, its radius, and the share of gold. */
	private static final int VEIN_CUBE = 10;
	private static final double VEIN_CHANCE = 0.12, VEIN_SMALLEST = 1.2, VEIN_BIGGEST = 2.4, VEIN_GOLD = 0.3;

	/** Whether a height (a face's local y) is in the core's rich outer layer. */
	public boolean inRichCore(int ly) {
		return ly < rockTop && ly >= rockTop - RICH_LAYER;
	}

	/** The raw metal of a vein at a body cell, or null. */
	public @Nullable Metal metalAt(int bx, int by, int bz) {
		int cx = Math.floorDiv(bx, VEIN_CUBE), cy = Math.floorDiv(by, VEIN_CUBE), cz = Math.floorDiv(bz, VEIN_CUBE);
		long h = PlanetUnderground.hash(seed ^ 0x3E7A_1L, cx, cy, cz);

		if (PlanetUnderground.unit(h) >= VEIN_CHANCE) {
			return null;
		}

		double mx = (cx + 0.2 + 0.6 * PlanetUnderground.unit(h * 3 + 1)) * VEIN_CUBE, my = (cy + 0.2 + 0.6 * PlanetUnderground.unit(h * 5 + 2)) * VEIN_CUBE;
		double mz = (cz + 0.2 + 0.6 * PlanetUnderground.unit(h * 7 + 3)) * VEIN_CUBE;
		double radius = VEIN_SMALLEST + (VEIN_BIGGEST - VEIN_SMALLEST) * PlanetUnderground.unit(h * 11 + 4);
		double dx = bx + 0.5 - mx, dy = by + 0.5 - my, dz = bz + 0.5 - mz;

		if (dx * dx + dy * dy + dz * dz > radius * radius) {
			return null;
		}

		return PlanetUnderground.unit(h * 13 + 5) < VEIN_GOLD ? Metal.RAW_GOLD : Metal.RAW_IRON;
	}
}
