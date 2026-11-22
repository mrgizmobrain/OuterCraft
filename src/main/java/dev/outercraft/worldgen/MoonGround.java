package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;

/**
 * What a moon's ground is made of near its surface, as pure math: a crust a few blocks thick over
 * deepslate. Highlands are stone, andesite, tuff and calcite with drifts of gravel; the dark seas
 * (low, flat plains of old lava) smooth basalt over basalt. Craters change that: floors of impact
 * melt (blackstone and smooth basalt) with ore in them, and now and then ice; central peaks of
 * stone rich in ore; bright blankets of gravel and tuff thrown out round them.
 */
public final class MoonGround {
	/** Blocks under the top that belong to the crust; below it is deepslate. */
	public static final int CRUST = 7;
	/** Melt lines a complex crater's floor this many blocks deep. */
	static final int MELT = 3;
	/** Ore in crater floors (the top few blocks) and central peaks: the chance per block. */
	static final double FLOOR_ORE = 0.035, PEAK_ORE = 0.06;
	/** The share of complex craters whose floor holds ice. */
	static final double ICY = 0.25;

	public enum Block {
		STONE,
		ANDESITE,
		TUFF,
		CALCITE,
		GRAVEL,
		BASALT,
		SMOOTH_BASALT,
		BLACKSTONE,
		PACKED_ICE,
		IRON_ORE,
		GOLD_ORE,
		REDSTONE_ORE,
		LAPIS_ORE,
		DIAMOND_ORE
	}

	/** What one column's surface is: where it is among the craters, how much of a dark sea, and the meteorite near it if any. */
	public record Column(CraterField.Spot spot, double sea, CraterField.@Nullable Crater meteorite, double mx, double my, double mz) {}

	private static final Map<BodySpec, MoonGround> CACHE = new ConcurrentHashMap<>();

	private final BodySpec body;
	private final PlanetTerrain terrain;
	private final CraterField craters;
	private final Noise3 drifts;
	private final long seed;

	public static MoonGround of(BodySpec body) {
		return CACHE.computeIfAbsent(body, MoonGround::new);
	}

	MoonGround(BodySpec body) {
		this.body = body;
		this.terrain = PlanetTerrain.of(body);
		this.craters = terrain.craters();
		this.drifts = new Noise3(body.seed() ^ 0xD21F_75L);
		this.seed = body.seed() ^ 0x300D_6E0DL;
	}

	/** The surface of the column whose top is in the direction of a point of the cube's surface. */
	public Column column(double sx, double sy, double sz) {
		CraterField.Spot spot = craters.spotAt(sx, sy, sz);
		CraterField.Crater meteorite = craters.meteoriteNear(sx, sy, sz, 2);
		Vector3d m = meteorite == null ? new Vector3d() : meteorite.meteoriteCenter(body.halfWidth(), new Vector3d());
		return new Column(spot, terrain.sea(sx, sy, sz), meteorite, m.x, m.y, m.z);
	}

	/** The seed a crater's meteorite is mixed by. */
	public long meteoriteSeed(CraterField.Crater crater) {
		return PlanetUnderground.hash(seed, crater.order(), 1, 2);
	}

	/**
	 * The block of a column's crust, {@code depth} blocks under its top, at body cell (bx, by, bz); or
	 * null below the crust, where the moon is deepslate (with the usual ores).
	 */
	public @Nullable Block blockAt(Column column, int bx, int by, int bz, int depth) {
		if (depth >= CRUST) {
			return null;
		}

		CraterField.Spot spot = column.spot();
		CraterField.Crater crater = spot.crater();
		long h = PlanetUnderground.hash(seed, bx, by, bz);

		switch (spot.zone()) {
			case FLOOR -> {
				if (crater.complex()) {
					if (depth == 0 && crater.roll(seed, 1) < ICY) {
						return Block.PACKED_ICE;
					}

					if (depth < MELT + 2 && PlanetUnderground.unit(h) < FLOOR_ORE) {
						return ore(PlanetUnderground.unit(h * 31 + 5));
					}

					if (depth < MELT) {
						// Melt in clumps.
						return PlanetUnderground.unit(PlanetUnderground.hash(seed, bx >> 1, by >> 1, bz >> 1)) < 0.55 ? Block.BLACKSTONE : Block.SMOOTH_BASALT;
					}
				} else if (depth < 2) {
					// A small crater's floor is rubble.
					return Block.GRAVEL;
				}
			}
			case PEAK -> {
				if (PlanetUnderground.unit(h) < PEAK_ORE) {
					return ore(PlanetUnderground.unit(h * 31 + 5));
				}

				return PlanetUnderground.unit(PlanetUnderground.hash(seed, bx >> 1, by >> 1, bz >> 1)) < 0.6 ? Block.STONE : Block.ANDESITE;
			}
			case EJECTA -> {
				if (depth < 2) {
					return PlanetUnderground.unit(PlanetUnderground.hash(seed, bx >> 1, by >> 1, bz >> 1)) < 0.5 ? Block.GRAVEL : Block.TUFF;
				}
			}
			default -> {
			}
		}

		return plain(column, bx, by, bz, depth);
	}

	/** The crust away from craters: a dark sea's basalt, or the highlands' mixed stone with drifts of gravel. */
	private Block plain(Column column, int bx, int by, int bz, int depth) {
		if (column.sea() > 0.5) {
			return depth == 0 ? Block.SMOOTH_BASALT : Block.BASALT;
		}

		if (depth < 2 && drifts.sample(bx / 18.0, by / 18.0, bz / 18.0) > 0.22) {
			return Block.GRAVEL;
		}

		double roll = PlanetUnderground.unit(PlanetUnderground.hash(seed + 1, Math.floorDiv(bx, 3), Math.floorDiv(by, 3), Math.floorDiv(bz, 3)));
		return roll < 0.5 ? Block.STONE : roll < 0.75 ? Block.ANDESITE : roll < 0.9 ? Block.TUFF : Block.CALCITE;
	}

	private static Block ore(double roll) {
		return roll < 0.45 ? Block.IRON_ORE : roll < 0.65 ? Block.GOLD_ORE : roll < 0.83 ? Block.REDSTONE_ORE : roll < 0.96 ? Block.LAPIS_ORE : Block.DIAMOND_ORE;
	}

	/** Roughly what the surface looks like from far away in the direction of a point of the cube's surface (RGB). */
	public int colorAt(double sx, double sy, double sz) {
		CraterField.Spot spot = craters.spotAt(sx, sy, sz);
		CraterField.Crater crater = spot.crater();
		boolean sea = terrain.sea(sx, sy, sz) > 0.5;

		return switch (spot.zone()) {
			case FLOOR -> crater.complex() ? crater.roll(seed, 1) < ICY ? 0xC6D4E6 : 0x34312F : 0x7E7A75;
			case PEAK -> 0x8C8A85;
			case EJECTA -> 0xBAB7AF;
			case WALL -> sea ? 0x56534F : 0x8E8B85;
			case PLAIN -> sea ? 0x4A4845 : 0x9D9A93;
		};
	}
}
