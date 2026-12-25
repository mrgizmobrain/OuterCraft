package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;

/**
 * Where the game's own sulfur caves are under a hothouse, as pure math in the body's own
 * coordinates, so they run on over cube edges like everything else underground.
 *
 * <p>They take up most of the ground from {@link #DEPTH} blocks down, in wide regions (a slow noise):
 * there the biome is the game's sulfur caves, with its springs, pools, spikes and creatures, and the
 * rock is banded with sulfur and cinnabar the way the game bands it (a noise of about 32 blocks with
 * finer detail, read against the same thresholds), only squashed a little so the bands lie flatter.
 * The caves themselves are the planet's own ({@link PlanetUnderground}).
 *
 * <p>Up on the surface, sulfur crusts the ground round vents and along the shores of the lava seas
 * ({@link #crust}).
 */
public final class SulfurCaves {
	/** Sulfur caves start this many blocks below the ground. */
	public static final int DEPTH = 16;
	/** How far apart the regions with and without sulfur caves are, in blocks at 1x. */
	private static final double ZONE_SCALE = 56;
	/** The zone noise above this is sulfur caves: about three fifths of the ground that is deep enough. */
	private static final double ZONE_FROM = -0.08;
	/** The bands: their size and finer detail in blocks, how much each counts, and how much flatter than wide they lie. */
	private static final double BAND_SCALE = 32, DETAIL_SCALE = 8, BAND_WEIGHT = 0.75, DETAIL_WEIGHT = 0.35, FLATTER = 1.6;

	/** How big the vents on the surface are, in blocks; where their noise is over the first value the ground is crusted with sulfur, over the second it glows (magma). */
	private static final double VENT_SCALE = 13, CRUST = 0.27, GLOWING = 0.45;
	/** Within this many blocks above a lava sea's level, the shore is crusted wherever the vent noise is over the second value. */
	private static final int SHORE_RISE = 2;
	private static final double SHORE_CRUST = -0.05;

	/** What a cell of rock in a sulfur cave is banded with. */
	public enum Band {
		SULFUR,
		CINNABAR
	}

	/** What a hothouse's ground is crusted with at the surface, round vents and along its lava seas. */
	public enum Crust {
		SULFUR,
		MAGMA
	}

	private static final Map<BodySpec, SulfurCaves> CACHE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private final Noise3 zone, bands, detail, vents;
	private final double zoneScale;

	public static SulfurCaves of(BodySpec body) {
		return CACHE.computeIfAbsent(body, SulfurCaves::new);
	}

	SulfurCaves(BodySpec body) {
		this.zone = new Noise3(body.seed() ^ 0x5011_F02CL);
		this.bands = new Noise3(body.seed() ^ 0x5011_BA2DL);
		this.detail = new Noise3(body.seed() ^ 0x5011_DE7AL);
		this.vents = new Noise3(body.seed() ^ 0x5011_7E27L);
		this.zoneScale = ZONE_SCALE * Math.sqrt(body.scale());
	}

	/**
	 * What the top block of a hothouse's ground is crusted with, or null for its plain red dust:
	 * sulfur round the vents that dot it (glowing magma at their middles) and along most of the shores
	 * of its lava seas, as sulfur crusts round real volcanic vents.
	 *
	 * @param ground the column's ground, relative to the nominal surface ({@link PlanetTerrain#groundOffset})
	 */
	public @Nullable Crust crust(int bx, int by, int bz, int ground) {
		double v = vents.fbm((bx + 0.5) / VENT_SCALE, (by + 0.5) / VENT_SCALE, (bz + 0.5) / VENT_SCALE, 2);

		if (v > GLOWING) {
			return Crust.MAGMA;
		}

		boolean shore = ground >= PlanetTerrain.SEA_LEVEL_OFFSET && ground <= PlanetTerrain.SEA_LEVEL_OFFSET + SHORE_RISE;
		return v > CRUST || shore && v > SHORE_CRUST ? Crust.SULFUR : null;
	}

	/**
	 * Whether a point (body coordinates) is in the sulfur caves.
	 *
	 * @param depth how far it is below the ground over it, in blocks
	 */
	public boolean contains(double bx, double by, double bz, double depth) {
		return depth >= DEPTH && zone.fbm(bx / zoneScale, by / zoneScale, bz / zoneScale, 2) > ZONE_FROM;
	}

	/** The band a cell of rock in the sulfur caves is in, or null where it is plain rock. */
	public @Nullable Band band(int bx, int by, int bz) {
		double x = bx + 0.5, y = (by + 0.5) * FLATTER, z = bz + 0.5;
		double g = BAND_WEIGHT * bands.sample(x / BAND_SCALE, y / BAND_SCALE, z / BAND_SCALE) + DETAIL_WEIGHT * detail.sample(x / DETAIL_SCALE, y / DETAIL_SCALE, z / DETAIL_SCALE);

		// The game's own thresholds: cinnabar, a gap of stone, sulfur, then cinnabar again.
		if (g >= -0.4 && g <= -0.1 || g > 0.4) {
			return Band.CINNABAR;
		}

		return g >= 0 && g <= 0.4 ? Band.SULFUR : null;
	}
}
