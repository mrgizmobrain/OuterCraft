package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;

/**
 * Which biome is where on a body, as pure math (no Minecraft types), so that the server's world
 * generation and a client drawing the planet from afar agree.
 *
 * <p>Like the ground's shape, temperature and humidity come from noise sampled in the body's own 3D
 * space, so biomes run on over cube edges. A planet's overall warmth and wetness come from its
 * {@link PlanetType}: temperate and ocean worlds are mild (a little warmer or cooler by their distance
 * to the star, wetter or drier by their seed), deserts hot and dry, frozen worlds cold; high ground is
 * colder. Moons and the lifeless types of planet have lifeless ground of their own ({@link #wasteOf}):
 * scorched worlds bare rock, hothouses a red waste (with the game's own sulfur caves deep under it,
 * {@link SulfurCaves}), frozen worlds snow and ice (with lush caves in the warm caverns under them,
 * {@link FrozenCaverns}), gas giants cloud.
 */
public final class PlanetClimate {
	/** Roughly how far apart (in blocks) regions of different temperature or humidity are. */
	private static final double CLIMATE_SCALE = 230;
	private static final double CAVE_BIOME_SCALE = 48;
	/** Cave biomes start this many blocks below the ground. */
	private static final int CAVE_BIOME_DEPTH = 16;
	/** How much colder each block of height makes it. */
	private static final double COOLING_PER_BLOCK = 0.02;
	/** Above this many hills' heights the ground is mountainside, and above the second, peaks: only mountain ranges reach either. */
	static final double SLOPES = 1.1, PEAKS = 1.9;
	/** Ground rising or falling at least this much per block is steep. */
	static final double STEEP = 1.0;
	/** The home planet's distance from the star, where the climate is mild on average. */
	private static final double MILD_DISTANCE = dev.outercraft.physics.GravityField.HOME_ORBIT_RADIUS;
	/** Desert worlds' overall temperature and humidity: hot and dry, so sand and badlands. */
	static final double DESERT_WARMTH = 1.05, DESERT_HUMIDITY = -0.15;
	/** Desert worlds are never wetter than this: no jungles. */
	static final double DESERT_WETTEST = 0.25;
	/** Frozen worlds' overall temperature: snow and ice nearly everywhere. */
	static final double FROZEN_WARMTH = -0.95;

	private static final Map<BodySpec, PlanetClimate> CACHE = new ConcurrentHashMap<>();

	private final BodySpec body;
	private final PlanetTerrain terrain;
	private final Noise3 temperatureNoise, humidityNoise, caveNoise;
	private final double baseTemperature, baseHumidity;
	/** A planet's type; null for moons. */
	private final @Nullable PlanetType type;
	/** The lifeless ground of moons and lifeless types of planet (see {@link #wasteOf}), or null for living worlds. */
	private final @Nullable PlanetBiome waste;
	/** A frozen world's caverns, else null. */
	private final @Nullable FrozenCaverns caverns;
	/** A hothouse's sulfur caves, else null. */
	private final @Nullable SulfurCaves sulfur;
	/** How big biome patches are: bigger planets get more biomes, not just bigger ones, so this grows with only the square root of the world's size. */
	private final double climateScale;

	/** Shared, thread-safe climate for a body. */
	public static PlanetClimate of(Universe universe, BodySpec body) {
		return CACHE.computeIfAbsent(body, b -> new PlanetClimate(b, starDistance(universe, b)));
	}

	/** How far the body (or, for a moon, its planet) is from the star on average. */
	static double starDistance(Universe universe, BodySpec body) {
		BodySpec planet = body;

		while (planet.orbit() != null) {
			BodySpec parent = universe.parent(planet);

			if (parent == null || parent.isStar()) {
				break;
			}

			planet = parent;
		}

		return planet.orbit() == null ? MILD_DISTANCE * body.scale() : planet.orbit().semiMajorAxis();
	}

	PlanetClimate(BodySpec body, double starDistance) {
		this.body = body;
		this.terrain = PlanetTerrain.of(body);
		this.temperatureNoise = new Noise3(body.seed() ^ 0x7E3F_A11CL);
		this.humidityNoise = new Noise3(body.seed() ^ 0x4D1D_17E5L);
		this.caveNoise = new Noise3(body.seed() ^ 0x0CA7_E5B1L);
		this.type = body.kind() == BodySpec.Kind.PLANET ? PlanetType.of(body) : null;
		double byDistance = 0.15 + 0.9 * Math.log(MILD_DISTANCE * body.scale() / Math.max(1, starDistance));
		// Each planet a little wetter or drier than the next; the home planet exactly in between.
		double bySeed = body.index() == 0 ? 0 : (((body.seed() >>> 20) & 0xFF) / 255.0 - 0.5) * 0.6;

		if (type == null) {
			this.baseTemperature = byDistance;
			this.baseHumidity = bySeed;
		} else {
			// Temperate and ocean worlds are mild, a little warmer or cooler by distance; deserts hot and dry, frozen worlds cold.
			this.baseTemperature = switch (type) {
				case DESERT -> DESERT_WARMTH;
				case FROZEN -> FROZEN_WARMTH;
				case TEMPERATE, OCEAN -> 0.15 + 0.5 * (byDistance - 0.15);
				default -> byDistance;
			};
			this.baseHumidity = switch (type) {
				case DESERT -> DESERT_HUMIDITY;
				case OCEAN -> bySeed + 0.2;
				default -> bySeed;
			};
		}

		this.waste = body.kind() == BodySpec.Kind.MOON ? PlanetBiome.BARREN : wasteOf(type);
		this.caverns = type != null && type.livesBelow() ? FrozenCaverns.of(body) : null;
		this.sulfur = type != null && type.hasSulfurCaves() ? SulfurCaves.of(body) : null;
		this.climateScale = CLIMATE_SCALE * Math.sqrt(body.scale());
	}

	/**
	 * The ground of a lifeless type of planet, where nothing lives: hothouses red dust and rock,
	 * frozen worlds snow and ice, gas giants cloud, the rest bare rock; null for living worlds.
	 */
	public static @Nullable PlanetBiome wasteOf(@Nullable PlanetType type) {
		if (type == null || !type.lifeless()) {
			return null;
		}

		return switch (type) {
			case HOTHOUSE -> PlanetBiome.RED_WASTE;
			case FROZEN -> PlanetBiome.FROZEN_WASTE;
			case GAS_GIANT -> PlanetBiome.CLOUD_DECK;
			default -> PlanetBiome.BARREN;
		};
	}

	public BodySpec body() {
		return body;
	}

	/** The planet's overall temperature: around 0.15 for the home planet, higher nearer the star. */
	public double baseTemperature() {
		return baseTemperature;
	}

	/** Temperature at a point of the surface (body coordinates on the cube), before height cools it. */
	double temperature(double sx, double sy, double sz) {
		return baseTemperature + 1.6 * temperatureNoise.fbm(sx / climateScale, sy / climateScale, sz / climateScale, 2);
	}

	double humidity(double sx, double sy, double sz) {
		double h = baseHumidity + 1.6 * humidityNoise.fbm(sx / climateScale, sy / climateScale, sz / climateScale, 2);
		return type == PlanetType.DESERT ? Math.min(h, DESERT_WETTEST) : h;
	}

	/**
	 * The biome at the surface of one block column of a face.
	 *
	 * @param groundOffset {@link PlanetTerrain#groundOffset} of the column
	 */
	public PlanetBiome surfaceBiome(CubeFace face, int lx, int lz, int groundOffset) {
		if (waste != null) {
			return waste;
		}

		Vector3d s = terrain.surfacePoint(face, lx, lz, groundOffset, new Vector3d());
		return surfaceBiomeAt(s.x, s.y, s.z, groundOffset == PlanetTerrain.NO_GROUND ? 0 : groundOffset);
	}

	/**
	 * The biome of the surface in the direction of the point (sx, sy, sz) on the cube's surface (body
	 * coordinates), where the ground is {@code ground} blocks above the nominal surface.
	 */
	public PlanetBiome surfaceBiomeAt(double sx, double sy, double sz, int ground) {
		if (waste != null) {
			return waste;
		}

		double t = temperature(sx, sy, sz) - COOLING_PER_BLOCK / body.scale() * Math.max(0, ground);
		int amplitude = body.terrainAmplitude();
		// Only mountainsides ask how steep they are: it takes a few more samples of the ground.
		boolean steep = amplitude > 0 && ground >= SLOPES * amplitude && terrain.steepness(sx, sy, sz) >= STEEP;
		return type == PlanetType.DESERT ? chooseDesert(t, humidity(sx, sy, sz), ground, amplitude, steep) : choose(t, humidity(sx, sy, sz), ground, amplitude, steep);
	}

	/** The biome for any point of a body (body coordinates), including the cave biomes deep underground. */
	public PlanetBiome biomeAt(double bx, double by, double bz) {
		if (waste != null) {
			// A frozen world's life is all in its caverns.
			if (caverns != null) {
				return caverns.isCavernZone(bx, by, bz) ? PlanetBiome.LUSH_CAVES : waste;
			}

			// A hothouse's deep ground is mostly the game's sulfur caves.
			if (sulfur != null) {
				double height = CubeFace.height(bx, by, bz), k = body.halfWidth() / Math.max(height, 1e-9);
				double depth = body.halfWidth() + terrain.heightAt(bx * k, by * k, bz * k) - height;
				return sulfur.contains(bx, by, bz, depth) ? PlanetBiome.SULFUR_CAVES : waste;
			}

			return waste;
		}

		// The point on the cube's surface in the same direction from the center, and the ground there.
		double height = CubeFace.height(bx, by, bz);
		int r = body.halfWidth();
		double k = r / Math.max(height, 1e-9);
		double sx = bx * k, sy = by * k, sz = bz * k;
		int ground = terrain.heightAt(sx, sy, sz);
		PlanetBiome surface = surfaceBiomeAt(sx, sy, sz, ground);

		double depth = r + ground - height;

		if (depth >= CAVE_BIOME_DEPTH) {
			double c = caveNoise.fbm(bx / CAVE_BIOME_SCALE, by / CAVE_BIOME_SCALE, bz / CAVE_BIOME_SCALE, 2);

			if (c > 0.22) {
				return PlanetBiome.LUSH_CAVES;
			}

			if (c < -0.22) {
				return PlanetBiome.DRIPSTONE_CAVES;
			}
		}

		return surface;
	}

	/**
	 * A desert world's biome (until 6c.4's deserts get their own): warm shallow seas, sand and badlands
	 * below, bare rock and eroded badlands up high, savanna where it is least dry. Height cools it,
	 * but never into meadows or woods; only the coldest peaks take snow.
	 */
	static PlanetBiome chooseDesert(double t, double h, int ground, int amplitude, boolean steep) {
		if (ground < PlanetTerrain.SEA_LEVEL_OFFSET - 2) {
			return t < 0.6 ? PlanetBiome.LUKEWARM_OCEAN : PlanetBiome.WARM_OCEAN;
		}

		if (amplitude > 0 && ground >= PEAKS * amplitude) {
			return t < 0.2 ? PlanetBiome.SNOWY_SLOPES : PlanetBiome.STONY_PEAKS;
		}

		if (amplitude > 0 && ground >= SLOPES * amplitude || ground >= Math.max(10, 0.7 * amplitude)) {
			return steep ? PlanetBiome.STONY_PEAKS : PlanetBiome.BADLANDS;
		}

		return h < -0.25 ? PlanetBiome.BADLANDS : h < 0.15 ? PlanetBiome.DESERT : PlanetBiome.SAVANNA;
	}

	/**
	 * The biome for a temperature (already cooled by height), humidity, height (relative to the
	 * nominal surface) and whether the ground is steep there.
	 */
	static PlanetBiome choose(double t, double h, int ground, int amplitude, boolean steep) {
		if (ground < PlanetTerrain.SEA_LEVEL_OFFSET - 2) {
			if (t < -0.45) {
				return PlanetBiome.FROZEN_OCEAN;
			}

			if (t < -0.1) {
				return PlanetBiome.COLD_OCEAN;
			}

			if (t < 0.35) {
				return PlanetBiome.OCEAN;
			}

			return t < 0.6 ? PlanetBiome.LUKEWARM_OCEAN : PlanetBiome.WARM_OCEAN;
		}

		// Mountain peaks: ice where it is coldest, snowy crests, or bare rock on warm worlds.
		if (amplitude > 0 && ground >= PEAKS * amplitude) {
			if (t < -0.85) {
				return PlanetBiome.FROZEN_PEAKS;
			}

			if (t < 0.2) {
				return steep ? PlanetBiome.JAGGED_PEAKS : PlanetBiome.SNOWY_SLOPES;
			}

			return PlanetBiome.STONY_PEAKS;
		}

		// Mountainsides: snowy woods or slopes up high, meadows or crags lower down.
		if (amplitude > 0 && ground >= SLOPES * amplitude) {
			if (t < -0.5) {
				return steep ? PlanetBiome.SNOWY_SLOPES : PlanetBiome.GROVE;
			}

			if (t < 0.45) {
				return steep ? PlanetBiome.WINDSWEPT_HILLS : PlanetBiome.MEADOW;
			}

			if (steep) {
				return PlanetBiome.STONY_PEAKS;
			}
		}

		// High hills.
		if (ground >= Math.max(10, 0.7 * amplitude)) {
			if (t < -0.5) {
				return PlanetBiome.SNOWY_SLOPES;
			}

			if (t < 0.5) {
				return PlanetBiome.MEADOW;
			}
		}

		if (h > 0.35 && ground <= 3 && t > -0.1 && t < 0.6) {
			return PlanetBiome.SWAMP;
		}

		if (t < -0.45) {
			return h < -0.3 ? PlanetBiome.ICE_SPIKES : h < 0.15 ? PlanetBiome.SNOWY_PLAINS : PlanetBiome.SNOWY_TAIGA;
		}

		if (t < -0.1) {
			return h < -0.25 ? PlanetBiome.PLAINS : h < 0.3 ? PlanetBiome.TAIGA : PlanetBiome.OLD_GROWTH_SPRUCE_TAIGA;
		}

		if (t < 0.3) {
			if (h < -0.3) {
				return PlanetBiome.PLAINS;
			}

			if (h < -0.05) {
				return PlanetBiome.FOREST;
			}

			if (h < 0.15) {
				return PlanetBiome.BIRCH_FOREST;
			}

			return h < 0.3 ? PlanetBiome.FLOWER_FOREST : PlanetBiome.DARK_FOREST;
		}

		if (t < 0.6) {
			if (h < -0.2) {
				return PlanetBiome.SAVANNA;
			}

			if (h < 0.2) {
				return PlanetBiome.SUNFLOWER_PLAINS;
			}

			return h < 0.4 ? PlanetBiome.SPARSE_JUNGLE : PlanetBiome.JUNGLE;
		}

		return h < -0.25 ? PlanetBiome.BADLANDS : h < 0.3 ? PlanetBiome.DESERT : PlanetBiome.JUNGLE;
	}
}
