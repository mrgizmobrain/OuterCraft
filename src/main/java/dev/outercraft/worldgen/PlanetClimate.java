package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/**
 * Which biome is where on a body, as pure math (no Minecraft types), so that the server's world
 * generation and a client drawing the planet from afar agree.
 *
 * <p>Like the ground's shape, temperature and humidity come from noise sampled in the body's own 3D
 * space, so biomes run on over cube edges. A planet's overall warmth comes from its distance to the
 * star (inner planets are deserts and jungles, outer ones ice), its overall wetness from its seed;
 * high ground is colder. Moons are bare rock.
 */
public final class PlanetClimate {
	/** Roughly how far apart (in blocks) regions of different temperature or humidity are. */
	private static final double CLIMATE_SCALE = 230;
	private static final double CAVE_BIOME_SCALE = 48;
	/** Cave biomes start this many blocks below the ground. */
	private static final int CAVE_BIOME_DEPTH = 16;
	/** How much colder each block of height makes it. */
	private static final double COOLING_PER_BLOCK = 0.02;
	/** The home planet's distance from the star, where the climate is mild on average. */
	private static final double MILD_DISTANCE = dev.outercraft.physics.GravityField.HOME_ORBIT_RADIUS;

	private static final Map<BodySpec, PlanetClimate> CACHE = new ConcurrentHashMap<>();

	private final BodySpec body;
	private final PlanetTerrain terrain;
	private final Noise3 temperatureNoise, humidityNoise, caveNoise;
	private final double baseTemperature, baseHumidity;
	private final boolean barren;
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
		this.baseTemperature = 0.15 + 0.9 * Math.log(MILD_DISTANCE * body.scale() / Math.max(1, starDistance));
		// Each planet a little wetter or drier than the next; the home planet exactly in between.
		this.baseHumidity = body.index() == 0 ? 0 : (((body.seed() >>> 20) & 0xFF) / 255.0 - 0.5) * 0.6;
		this.barren = body.kind() == BodySpec.Kind.MOON;
		this.climateScale = CLIMATE_SCALE * Math.sqrt(body.scale());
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
		return baseHumidity + 1.6 * humidityNoise.fbm(sx / climateScale, sy / climateScale, sz / climateScale, 2);
	}

	/**
	 * The biome at the surface of one block column of a face.
	 *
	 * @param groundOffset {@link PlanetTerrain#groundOffset} of the column
	 */
	public PlanetBiome surfaceBiome(CubeFace face, int lx, int lz, int groundOffset) {
		if (barren) {
			return PlanetBiome.BARREN;
		}

		int r = body.halfWidth();
		Rot90 rot = face.localToBody();
		double cx = lx + 0.5, cz = lz + 0.5;
		double sx = rot.applyX(cx, r, cz), sy = rot.applyY(cx, r, cz), sz = rot.applyZ(cx, r, cz);
		int ground = groundOffset == PlanetTerrain.NO_GROUND ? 0 : groundOffset;
		double t = temperature(sx, sy, sz) - COOLING_PER_BLOCK / body.scale() * Math.max(0, ground);
		return choose(t, humidity(sx, sy, sz), ground, body.terrainAmplitude());
	}

	/** The biome for any point of a body (body coordinates), including the cave biomes deep underground. */
	public PlanetBiome biomeAt(double bx, double by, double bz) {
		if (barren) {
			return PlanetBiome.BARREN;
		}

		// The column this point is in: straight down (or up) to the face that owns it.
		CubeFace face = CubeFace.owner(bx, by, bz);
		Rot90 toLocal = face.bodyToLocal();
		double lx = toLocal.applyX(bx, by, bz), ly = toLocal.applyY(bx, by, bz), lz = toLocal.applyZ(bx, by, bz);
		int r = body.halfWidth();
		// Scale the point out (or in) to the cube's surface, keeping its direction from the center.
		double scale = r / Math.max(Math.abs(ly), 1e-9);
		int columnX = clampToFace((int) Math.floor(lx * scale), r), columnZ = clampToFace((int) Math.floor(lz * scale), r);
		int ground = terrain.groundOffset(face, columnX, columnZ);
		PlanetBiome surface = surfaceBiome(face, columnX, columnZ, ground);

		double depth = r + (ground == PlanetTerrain.NO_GROUND ? 0 : ground) - ly;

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

	private static int clampToFace(int v, int r) {
		return Math.max(-r, Math.min(r - 1, v));
	}

	/** The biome for a temperature, humidity and height (relative to the nominal surface). */
	static PlanetBiome choose(double t, double h, int ground, int amplitude) {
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

		if (ground >= Math.max(10, 0.7 * amplitude)) {
			if (t < 0.0) {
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
