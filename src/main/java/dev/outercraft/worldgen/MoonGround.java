package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;

/**
 * What a cratered body's ground is made of near its surface, as pure math: a crust a few blocks
 * thick, over deepslate on a moon and over a planet's usual rock on a scorched world.
 *
 * <p>A moon's highlands are stone, andesite, tuff and calcite with drifts of gravel; its dark seas
 * (low, flat plains of old lava) smooth basalt over basalt. Craters change that: floors of impact melt
 * (blackstone and smooth basalt) with ore in them, and now and then ice; central peaks of stone rich in
 * ore; bright blankets of gravel and tuff thrown out round them.
 *
 * <p>A scorched world, baked by its star, is darker: highlands of stone, tuff, andesite and basalt,
 * smooth plains of blackstone and basalt in its basins, still-glowing magma in the melt of its crater
 * floors and never any ice. It is rich in metal (as a real world that close to its star is, its iron
 * core a big share of it): more ore in its craters, most of it iron, gold and copper, and bright
 * gravel and calcite thrown out round fresh craters.
 */
public final class MoonGround {
	/** Blocks under the top that belong to the crust; below it is deepslate. */
	public static final int CRUST = 7;
	/** Melt lines a complex crater's floor this many blocks deep. */
	static final int MELT = 3;
	/** Ore in crater floors (the top few blocks) and central peaks: the chance per block. */
	static final double FLOOR_ORE = 0.035, PEAK_ORE = 0.06;
	/** On a scorched world, this many times as much. */
	static final double SCORCHED_ORE = 1.6;
	/** The share of complex craters whose floor holds ice (on moons only). */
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
		MAGMA,
		PACKED_ICE,
		IRON_ORE,
		COPPER_ORE,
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
	/** A scorched world (a planet), not a moon. */
	private final boolean scorched;

	/** The ground of a body with craters: a moon or a scorched world. */
	public static MoonGround of(BodySpec body) {
		return CACHE.computeIfAbsent(body, MoonGround::new);
	}

	MoonGround(BodySpec body) {
		this.body = body;
		this.terrain = PlanetTerrain.of(body);
		this.craters = terrain.craters();
		this.drifts = new Noise3(body.seed() ^ 0xD21F_75L);
		this.seed = body.seed() ^ 0x300D_6E0DL;
		this.scorched = body.kind() == BodySpec.Kind.PLANET;
	}

	/** Whether this is a scorched world's ground (over a planet's rock), not a moon's (over deepslate). */
	public boolean scorched() {
		return scorched;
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

	/** Whether a crater's floor holds ice: a quarter of a moon's complex craters, never a scorched world's. */
	public boolean icy(CraterField.Crater crater) {
		return !scorched && crater.complex() && crater.roll(seed, 1) < ICY;
	}

	/**
	 * The block of a column's crust, {@code depth} blocks under its top, at body cell (bx, by, bz); or
	 * null below the crust, where the body is its usual rock (with the usual ores).
	 */
	public @Nullable Block blockAt(Column column, int bx, int by, int bz, int depth) {
		if (depth >= CRUST) {
			return null;
		}

		CraterField.Spot spot = column.spot();
		CraterField.Crater crater = spot.crater();
		long h = PlanetUnderground.hash(seed, bx, by, bz);
		double richness = scorched ? SCORCHED_ORE : 1;

		switch (spot.zone()) {
			case FLOOR -> {
				if (crater.complex()) {
					if (depth == 0 && icy(crater)) {
						return Block.PACKED_ICE;
					}

					if (depth < MELT + 2 && PlanetUnderground.unit(h) < FLOOR_ORE * richness) {
						return ore(PlanetUnderground.unit(h * 31 + 5));
					}

					if (depth < MELT) {
						// Melt in clumps; on a scorched world some of it still glows.
						double clump = PlanetUnderground.unit(PlanetUnderground.hash(seed, bx >> 1, by >> 1, bz >> 1));
						return scorched && clump < 0.18 ? Block.MAGMA : clump < 0.55 ? Block.BLACKSTONE : Block.SMOOTH_BASALT;
					}
				} else if (depth < 2) {
					// A small crater's floor is rubble.
					return Block.GRAVEL;
				}
			}
			case PEAK -> {
				if (PlanetUnderground.unit(h) < PEAK_ORE * richness) {
					return ore(PlanetUnderground.unit(h * 31 + 5));
				}

				return PlanetUnderground.unit(PlanetUnderground.hash(seed, bx >> 1, by >> 1, bz >> 1)) < 0.6 ? Block.STONE : Block.ANDESITE;
			}
			case EJECTA -> {
				if (depth < 2) {
					double clump = PlanetUnderground.unit(PlanetUnderground.hash(seed, bx >> 1, by >> 1, bz >> 1));
					return clump < 0.5 ? Block.GRAVEL : scorched ? Block.CALCITE : Block.TUFF;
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
			if (depth > 0) {
				return Block.BASALT;
			}

			// A scorched world's smooth plains: blackstone and smooth basalt in patches.
			return scorched && PlanetUnderground.unit(PlanetUnderground.hash(seed + 2, bx >> 2, by >> 2, bz >> 2)) < 0.55 ? Block.BLACKSTONE : Block.SMOOTH_BASALT;
		}

		if (depth < 2 && drifts.sample(bx / 18.0, by / 18.0, bz / 18.0) > 0.22) {
			return Block.GRAVEL;
		}

		double roll = PlanetUnderground.unit(PlanetUnderground.hash(seed + 1, Math.floorDiv(bx, 3), Math.floorDiv(by, 3), Math.floorDiv(bz, 3)));

		if (scorched) {
			return roll < 0.35 ? Block.STONE : roll < 0.65 ? Block.TUFF : roll < 0.85 ? Block.ANDESITE : Block.BASALT;
		}

		return roll < 0.5 ? Block.STONE : roll < 0.75 ? Block.ANDESITE : roll < 0.9 ? Block.TUFF : Block.CALCITE;
	}

	/** Ore for a crater: a moon's of every kind; a scorched world's mostly metal. */
	private Block ore(double roll) {
		if (scorched) {
			return roll < 0.42 ? Block.IRON_ORE : roll < 0.62 ? Block.GOLD_ORE : roll < 0.82 ? Block.COPPER_ORE : roll < 0.93 ? Block.REDSTONE_ORE : Block.DIAMOND_ORE;
		}

		return roll < 0.45 ? Block.IRON_ORE : roll < 0.65 ? Block.GOLD_ORE : roll < 0.83 ? Block.REDSTONE_ORE : roll < 0.96 ? Block.LAPIS_ORE : Block.DIAMOND_ORE;
	}

	/** Roughly what the surface looks like from far away in the direction of a point of the cube's surface (RGB). */
	public int colorAt(double sx, double sy, double sz) {
		CraterField.Spot spot = craters.spotAt(sx, sy, sz);
		CraterField.Crater crater = spot.crater();
		boolean sea = terrain.sea(sx, sy, sz) > 0.5;

		if (scorched) {
			return switch (spot.zone()) {
				case FLOOR -> crater.complex() ? 0x3A2E28 : 0x77716B;
				case PEAK -> 0x7F7A74;
				case EJECTA -> 0xB9B4AA;
				case WALL -> sea ? 0x3D3936 : 0x77716A;
				case PLAIN -> sea ? 0x2F2C2A : 0x7E7770;
			};
		}

		return switch (spot.zone()) {
			case FLOOR -> crater.complex() ? icy(crater) ? 0xC6D4E6 : 0x34312F : 0x7E7A75;
			case PEAK -> 0x8C8A85;
			case EJECTA -> 0xBAB7AF;
			case WALL -> sea ? 0x56534F : 0x8E8B85;
			case PLAIN -> sea ? 0x4A4845 : 0x9D9A93;
		};
	}
}
