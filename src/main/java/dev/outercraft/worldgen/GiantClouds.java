package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;

/**
 * What a gas giant is made of, as pure math in the body's own coordinates, from the outside in:
 *
 * <ul>
 * <li>a deck of big, thick cloud (powder snow, which anything without leather boots sinks through)
 * just under the giant's own drawn clouds: clumps with flat bases and billowing tops, and clear sky
 * between them to drop through;
 * <li>under the deck, a deep open sky where solid ground is as rare as caves are in rock: scattered
 * islands of denser stuff floating in it, in bands by depth as a real giant's cloud layers are
 * (ammonia ice; then the tan, brown and orange of its belts; then water ice; then dark rock above the
 * heat below);
 * <li>a sea of lava, standing for the ocean of liquid metal deep in a real giant, over
 * <li>a small rocky core round the indestructible one.
 * </ul>
 *
 * <p>Heights are measured the cube's way, as a face's local y: the deck, the sea and the core are
 * shells the shape of the cube, the same on every face.
 */
public final class GiantClouds {
	/** The deck's flat base and the highest its billows reach, in blocks above the nominal surface. */
	public static final int BASE = -10, TOP = 16;
	/** How far above the nominal surface the giant's drawn clouds lie: just over the deck's highest billows. */
	public static final double DRAWN_CLOUDS = TOP + 6;
	/** How big clumps of the deck and its billows are, in blocks (noise scales). */
	private static final double CLUMPS = 40, BILLOWS = 10;
	/** How much more cloud the deck's base has than its middle, and how fast it thins toward the top. */
	private static final double BASE_COVER = 0.15, THINNING = 1.3, BILLOWING = 0.35;
	/** How big islands are, and their rough edges, in blocks (noise scales); and how high the noise must reach for one. */
	private static final double ISLANDS = 28, ROUGH = 9, ROUGHNESS = 0.35, ISLAND = 0.39;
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

	private static final Map<BodySpec, GiantClouds> CACHE = new ConcurrentHashMap<>();

	private final Noise3 clumps, billows, islands, rough;
	private final int r, rockTop, seaTop;

	public static GiantClouds of(BodySpec body) {
		return CACHE.computeIfAbsent(body, GiantClouds::new);
	}

	GiantClouds(BodySpec body) {
		this.clumps = new Noise3(body.seed() ^ 0x5C4E_E5EBL);
		this.billows = new Noise3(body.seed() ^ 0x5C4E_E5E5L);
		this.islands = new Noise3(body.seed() ^ 0x15_7A_4D5L);
		this.rough = new Noise3(body.seed() ^ 0x2_0C6EL);
		int core = body.coreHalfWidth();
		this.r = body.halfWidth();
		this.rockTop = core + (int) Math.round(ROCKY_SHARE * (r - core));
		this.seaTop = rockTop + LAVA_DEPTH;
	}

	/** Cells (height above the center on a face) below this are the rocky core. */
	public int rockTop() {
		return rockTop;
	}

	/** Cells below this, down to the rocky core, are the lava sea. */
	public int seaTop() {
		return seaTop;
	}

	/** The lowest cell of the deck. */
	public int deckBase() {
		return r + BASE;
	}

	/** One above the highest cell of the deck. */
	public int deckTop() {
		return r + TOP;
	}

	/**
	 * What the cell with this middle (body coordinates) is, at this height (a face's local y), from the
	 * rocky core's top up; below that, rock.
	 */
	public Cell at(double x, double y, double z, int ly) {
		if (ly < seaTop) {
			return Cell.LAVA;
		}

		if (ly < r + BASE) {
			return isIsland(x, y, z) ? Cell.ISLAND : Cell.SKY;
		}

		if (ly < r + TOP) {
			return isCloud(x, y, z, ly) ? Cell.CLOUD : Cell.SKY;
		}

		return Cell.SKY;
	}

	/**
	 * Whether the deck has cloud here: where its clumps are thick enough for the height, so each clump
	 * has a flat base on the deck's base and a rounded top, thick ones billowing high.
	 */
	boolean isCloud(double x, double y, double z, int ly) {
		double t = (ly - (r + BASE) + 0.5) / (TOP - BASE);
		return clumps.sample(x / CLUMPS, y / CLUMPS, z / CLUMPS) + BILLOWING * billows.sample(x / BILLOWS, y / BILLOWS, z / BILLOWS) + BASE_COVER - THINNING * t * t > 0;
	}

	/** Whether an island floats here, under the deck. */
	boolean isIsland(double x, double y, double z) {
		return islands.sample(x / ISLANDS, y / ISLANDS, z / ISLANDS) + ROUGHNESS * rough.sample(x / ROUGH, y / ROUGH, z / ROUGH) > ISLAND;
	}

	/** Which band an island at this height is in. */
	public Band band(int ly) {
		double share = (r + BASE - 0.5 - ly) / (double) (r + BASE - seaTop);
		return share < 0.3 ? Band.AMMONIA : share < 0.6 ? Band.BELTS : share < 0.8 ? Band.WATER_ICE : Band.DEEP;
	}
}
