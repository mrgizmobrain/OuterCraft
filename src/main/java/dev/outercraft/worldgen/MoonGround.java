package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;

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
 *
 * <p>An icy moon's crust is far thicker (see {@link IcyMoon}): snow over packed ice, bluer deeper
 * down, its cracks stained brown, its few craters' floors bare ice, and under it the ocean. A volcanic
 * moon's plains are sulfur in every shade, white frost through yellow and orange to red, in patches;
 * its dark seas are old flows of lava; under the top its rock is streaked with sulfur and cinnabar.
 * Its volcanoes' own ground is {@link VolcanoField}'s.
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
		COAL_ORE,
		IRON_ORE,
		COPPER_ORE,
		GOLD_ORE,
		REDSTONE_ORE,
		LAPIS_ORE,
		DIAMOND_ORE,
		EMERALD_ORE,
		// An icy moon's.
		AIR,
		SNOW,
		BLUE_ICE,
		TERRACOTTA,
		BROWN_TERRACOTTA,
		// A volcanic moon's.
		SULFUR,
		CINNABAR,
		WHITE_TERRACOTTA,
		YELLOW_TERRACOTTA,
		ORANGE_TERRACOTTA,
		RED_TERRACOTTA,
		RED_SAND
	}

	/** What one column's surface is: where it is among the craters, how much of a dark sea, and the meteorite near it if any. */
	public record Column(CraterField.Spot spot, double sea, CraterField.@Nullable Crater meteorite, double mx, double my, double mz, IcyMoon.@Nullable Column icy) {}

	/** What kind of cratered body it is. */
	public enum Kind {
		ROCKY,
		SCORCHED,
		ICY,
		VOLCANIC
	}

	private static final Map<BodySpec, MoonGround> CACHE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private final BodySpec body;
	private final PlanetTerrain terrain;
	private final CraterField craters;
	private final Noise3 drifts;
	private final long seed;
	/** What kind of cratered body it is, and an icy moon's crust and ocean (else null). */
	private final Kind kind;
	private final @Nullable IcyMoon icyMoon;
	/** A scorched world (a planet), not a moon; and one made by the rules since 2026-12-23, whose crust is of its own blocks ({@link WorldLook}) as its rock is. */
	private final boolean scorched, varied;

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
		PlanetTraits world = PlanetTraits.of(body);
		this.varied = scorched && world != null && world.terrain() != null && world.terrain().variety() != null;
		this.kind = scorched ? Kind.SCORCHED : world != null && world.has(PlanetTraits.Feature.ICY_CRUST) ? Kind.ICY
				: world != null && world.has(PlanetTraits.Feature.VOLCANOES) ? Kind.VOLCANIC : Kind.ROCKY;
		this.icyMoon = terrain.icy();
	}

	/** Whether this is a scorched world's ground (over a planet's rock), not a moon's (over deepslate). */
	public boolean scorched() {
		return scorched;
	}

	/** Whether it is a scorched world whose crust is of the blocks its look says ({@link WorldLook#swap}); before, only the rock under it was. */
	public boolean varied() {
		return varied;
	}

	/** What kind of cratered body it is. */
	public Kind kind() {
		return kind;
	}

	/** An icy moon's crust and hidden ocean, or null for other bodies. */
	public @Nullable IcyMoon icyMoon() {
		return icyMoon;
	}

	/** The surface of the column whose top is in the direction of a point of the cube's surface (on the face that point is on). */
	public Column column(double sx, double sy, double sz) {
		CubeFace face = CubeFace.owner(sx, sy, sz);
		Rot90 toLocal = face.bodyToLocal();
		return column(face, (int) Math.floor(toLocal.applyX(sx, sy, sz)), (int) Math.floor(toLocal.applyZ(sx, sy, sz)), sx, sy, sz);
	}

	/**
	 * The surface of a block column of a face (face-local {@code lx, lz}), whose top is in the direction
	 * of a point of the cube's surface.
	 */
	public Column column(CubeFace face, int lx, int lz, double sx, double sy, double sz) {
		CraterField.Spot spot = craters.spotAt(sx, sy, sz);
		CraterField.Crater meteorite = craters.meteoriteNear(sx, sy, sz, 2);
		Vector3d m = meteorite == null ? new Vector3d() : meteorite.meteoriteCenter(body.halfWidth(), new Vector3d());
		return new Column(spot, terrain.sea(sx, sy, sz), meteorite, m.x, m.y, m.z, icyMoon == null ? null : icyMoon.column(face, lx, lz, sx, sy, sz));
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
		if (column.icy() != null) {
			return depth < column.icy().thickness() ? ice(column, bx, by, bz, depth) : null;
		}

		if (depth >= CRUST) {
			return null;
		}

		if (kind == Kind.VOLCANIC) {
			return volcanic(column, bx, by, bz, depth);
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
						return ore(crater, PlanetUnderground.unit(h * 31 + 5));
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
					return ore(crater, PlanetUnderground.unit(h * 31 + 5));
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

	/** Within this many blocks of a crack's middle its groove is stained dark brown, a block deep. */
	static final double GROOVE_STAIN = 1.2;
	/** Round a geyser's shaft, out to this many blocks from its middle, its mouth is bright blue ice. */
	static final double GEYSER_MOUTH = 3;

	/**
	 * An icy moon's crust: snow over packed ice, bluer deeper down; the cracks' grooves dark brown and
	 * their ridges stained a lighter brown fading into the snow; crater floors bare ice; round a
	 * geyser's shaft (which is open) blue ice.
	 */
	private Block ice(Column column, int bx, int by, int bz, int depth) {
		IcyMoon.Column ice = column.icy();
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(seed + 11, bx, by, bz));
		double clump = PlanetUnderground.unit(PlanetUnderground.hash(seed + 12, bx >> 1, by >> 1, bz >> 1));

		if (ice.geyser() != null && ice.fromGeyser() <= IcyMoon.SHAFT) {
			return Block.AIR;
		}

		if (ice.geyser() != null && ice.fromGeyser() < GEYSER_MOUTH && depth < 3) {
			return roll < 0.65 ? Block.BLUE_ICE : Block.PACKED_ICE;
		}

		if (depth == 0) {
			CraterField.Spot spot = column.spot();

			if (spot.zone() == CraterField.Zone.FLOOR || spot.zone() == CraterField.Zone.PEAK) {
				return clump < 0.4 ? Block.BLUE_ICE : Block.PACKED_ICE;
			}

			double crack = ice.crack(), stain = icyMoon.stain();

			if (crack < GROOVE_STAIN) {
				return roll < 0.7 ? Block.BROWN_TERRACOTTA : Block.TERRACOTTA;
			}

			// The ridges' stain, fading out into the snow.
			if (crack < stain && roll < 1.1 - 0.9 * (crack - GROOVE_STAIN) / (stain - GROOVE_STAIN)) {
				return roll < 0.15 ? Block.BROWN_TERRACOTTA : Block.TERRACOTTA;
			}
		}

		if (depth == 1 && ice.crack() < GROOVE_STAIN) {
			return Block.BROWN_TERRACOTTA;
		}

		if (depth <= 2) {
			return clump < 0.12 ? Block.PACKED_ICE : Block.SNOW;
		}

		return depth < 0.55 * ice.thickness() ? clump < 0.25 ? Block.BLUE_ICE : Block.PACKED_ICE : clump < 0.5 ? Block.BLUE_ICE : Block.PACKED_ICE;
	}

	/** A volcanic moon's plains change color over this many blocks at 1x. */
	static final double PATCHES = 18;
	/** In its crust under the top two blocks, the share of sulfur and cinnabar. */
	static final double CRUST_SULFUR = 0.25, CRUST_CINNABAR = 0.1;

	/**
	 * A volcanic moon's crust: plains of sulfur in patches of every shade from white frost through
	 * yellow and orange to red; dark flows of old lava where a rocky moon has its seas; crater floors of
	 * fresh melt; under the top, rock streaked with sulfur and cinnabar.
	 */
	private Block volcanic(Column column, int bx, int by, int bz, int depth) {
		CraterField.Spot spot = column.spot();
		double roll = PlanetUnderground.unit(PlanetUnderground.hash(seed + 21, bx, by, bz));

		if (spot.zone() == CraterField.Zone.FLOOR && depth < MELT) {
			return roll < 0.5 ? Block.BLACKSTONE : Block.SMOOTH_BASALT;
		}

		if (spot.zone() == CraterField.Zone.PEAK) {
			return Block.TUFF;
		}

		if (depth >= 2) {
			double vein = PlanetUnderground.unit(PlanetUnderground.hash(seed + 22, bx >> 2, by >> 2, bz >> 2));
			return vein < CRUST_SULFUR ? Block.SULFUR : vein < CRUST_SULFUR + CRUST_CINNABAR ? Block.CINNABAR : roll < 0.5 ? Block.TUFF : roll < 0.8 ? Block.BASALT : Block.STONE;
		}

		if (column.sea() > 0.5) {
			return depth > 0 ? Block.BASALT : roll < 0.4 ? Block.BLACKSTONE : roll < 0.7 ? Block.SMOOTH_BASALT : Block.BASALT;
		}

		double scale = PATCHES * Math.sqrt(body.scale());
		double shade = drifts.sample(bx / scale, by / scale, bz / scale);

		// Now and then a block of the next shade over, so the patches mottle into one another.
		if (roll < 0.12) {
			shade += roll < 0.06 ? 0.25 : -0.25;
		}

		return shade(shade, roll);
	}

	/** A volcanic moon's plains by shade: white frost, sulfur, yellow, orange, red. */
	private static Block shade(double shade, double roll) {
		if (shade < -0.4) {
			return roll < 0.75 ? Block.WHITE_TERRACOTTA : Block.CALCITE;
		}

		if (shade < -0.1) {
			return Block.SULFUR;
		}

		if (shade < 0.15) {
			return Block.YELLOW_TERRACOTTA;
		}

		if (shade < 0.4) {
			return Block.ORANGE_TERRACOTTA;
		}

		return roll < 0.5 ? Block.RED_SAND : Block.RED_TERRACOTTA;
	}

	/**
	 * Ore for a crater: of the one kind its meteorite is (see {@link Meteorite#kind}), whether or not one is left under
	 * it, so a crater is an iron crater or a copper one (asked for on 2026-12-21; until then each held ore of every kind,
	 * emeralds among them); a coal crater's with a diamond now and then.
	 */
	private Block ore(CraterField.Crater crater, double roll) {
		return switch (Meteorite.kind(meteoriteSeed(crater))) {
			case IRON -> Block.IRON_ORE;
			case COPPER -> Block.COPPER_ORE;
			case GOLD -> Block.GOLD_ORE;
			case COAL -> roll < 0.04 ? Block.DIAMOND_ORE : Block.COAL_ORE;
		};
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

		if (icyMoon != null) {
			double crack = icyMoon.crack(sx, sy, sz);
			return spot.zone() == CraterField.Zone.FLOOR || spot.zone() == CraterField.Zone.PEAK ? 0xB4CCE6
					: crack < GROOVE_STAIN ? 0x6E4A34 : crack < icyMoon.stain() ? 0x9C6E50 : 0xE6ECF0;
		}

		if (kind == Kind.VOLCANIC) {
			VolcanoField volcanoes = terrain.volcanoes();
			VolcanoField.Spot on = volcanoes == null ? null : volcanoes.spotAt(sx, sy, sz, !Double.isNaN(volcanoes.lakeAt(sx, sy, sz)));

			if (on != null) {
				return switch (on.zone()) {
					case LAKE_BED -> 0xE0621C;
					case CRATER -> 0x2A2624;
					case RIM -> 0x6A6252;
					case FLANK, APRON -> on.flow() ? 0x26221F : 0x4C4740;
				};
			}

			if (spot.zone() == CraterField.Zone.FLOOR) {
				return 0x34302C;
			}

			if (sea) {
				return 0x302C29;
			}

			double scale = PATCHES * Math.sqrt(body.scale());
			return switch (shade(drifts.sample(sx / scale, sy / scale, sz / scale), 0.3)) {
				case WHITE_TERRACOTTA -> 0xE2DAC4;
				case SULFUR -> 0xD6C23E;
				case YELLOW_TERRACOTTA -> 0xBA8524;
				case ORANGE_TERRACOTTA -> 0xA05325;
				default -> 0x8F4A2C;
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
