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
 * to the star, wetter or drier by their seed), deserts dry and, by their warmth, mostly cold and rusty
 * ({@link #desertTemperature}), frozen worlds cold; high ground is colder. Desert and ocean worlds have
 * poles ({@link #latitudeShift}): warm round the equator, capped with ice or frozen seas at the poles.
 * Moons and the lifeless types of planet have lifeless ground of their own ({@link #wasteOf}):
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
	/** Desert worlds' overall humidity: dry, so sand and badlands where it is warm. */
	static final double DESERT_HUMIDITY = -0.15;
	/**
	 * A desert world's overall temperature follows its warmth: at the first value as mild as Cradle,
	 * colder or hotter by the second per unit of warmth, within the last two. Nearly all deserts are
	 * small worlds a little farther out than Cradle, so mostly cold and rusty, as Mars is; the rare one
	 * nearer the star is a hot sandy desert.
	 */
	static final double DESERT_MILD = 0.86, DESERT_SLOPE = 3.5, DESERT_COLDEST = -0.9, DESERT_HOTTEST = 1.1;
	/** On a desert world, below this temperature the ground is cold desert, and only peaks colder than the second take snow. */
	static final double DESERT_COLD = 0.0, DESERT_SNOW = -0.9;
	/**
	 * A desert's polar caps of ice reach down to this sine of latitude on the coldest desert, the second
	 * on the hottest, their edges wandering by the third either way. (A cube's corners, where its poles
	 * are, hold far more of its surface for their latitude than a ball's poles do, so these are high.)
	 */
	static final double CAP_COLDEST = 0.93, CAP_HOTTEST = 0.965, CAP_WANDERS = 0.035;
	/**
	 * By latitude, on desert and ocean worlds (whose climates were made with poles): warmer by the first
	 * value round the equator, colder by the second toward the poles (the two corners of the cube the
	 * planet spins about, see {@link PlanetTerrain#latitude}). Desert poles are colder, with less air
	 * to carry the warmth there.
	 */
	static final double EQUATOR_WARMTH = 0.35, DESERT_POLAR_COLD = 2.2, OCEAN_POLAR_COLD = 1.6;
	/** The poles' cold starts at the first sine of latitude and is full from the second. */
	static final double POLAR_FROM = 0.87, POLAR_FULL = 0.985;
	/** On an ocean world, sea floors deeper than this many hills' heights are the game's deep oceans. */
	public static final double DEEP_SEA = 1.5;
	/** How much temperature wanders over the surface (times a noise of about half a unit either way), and on an ocean world. */
	static final double SPREAD = 1.6, OCEAN_SPREAD = 0.8;
	/** Desert worlds are never wetter than this: no jungles. */
	static final double DESERT_WETTEST = 0.25;
	/** Frozen worlds' overall temperature: snow and ice nearly everywhere. */
	static final double FROZEN_WARMTH = -0.95;

	private static final Map<BodySpec, PlanetClimate> CACHE = new ConcurrentHashMap<>();

	private final BodySpec body;
	private final PlanetTerrain terrain;
	private final Noise3 temperatureNoise, humidityNoise, caveNoise;
	/** For biome mods ({@link ModdedBiomes}): the game's "weirdness" (which variant of a biome), and which region of their table. */
	private final Noise3 oddNoise, regionNoise;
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
	/** How much colder the poles are (0 for no poles in its climate). */
	private final double polarCold;
	/** How much the temperature wanders from place to place, by the noise: less on an ocean world, whose seas even it out. */
	private final double temperatureSpread;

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

		return planet.orbit() == null ? MILD_DISTANCE * body.scale() * body.orbits() : planet.orbit().semiMajorAxis();
	}

	PlanetClimate(BodySpec body, double starDistance) {
		this.body = body;
		this.terrain = PlanetTerrain.of(body);
		this.temperatureNoise = new Noise3(body.seed() ^ 0x7E3F_A11CL);
		this.humidityNoise = new Noise3(body.seed() ^ 0x4D1D_17E5L);
		this.caveNoise = new Noise3(body.seed() ^ 0x0CA7_E5B1L);
		this.oddNoise = new Noise3(body.seed() ^ 0x0DD5_3A17L);
		this.regionNoise = new Noise3(body.seed() ^ 0x2E61_0B5DL);
		this.type = body.kind() == BodySpec.Kind.PLANET ? PlanetType.of(body) : null;
		double byDistance = 0.15 + 0.9 * Math.log(MILD_DISTANCE * body.scale() * body.orbits() / Math.max(1, starDistance));
		// Each planet a little wetter or drier than the next; the home planet exactly in between.
		double bySeed = body.index() == 0 ? 0 : (((body.seed() >>> 20) & 0xFF) / 255.0 - 0.5) * 0.6;

		if (type == null) {
			this.baseTemperature = byDistance;
			this.baseHumidity = bySeed;
		} else {
			// Temperate and ocean worlds are mild, a little warmer or cooler by distance; deserts by their warmth, frozen worlds cold.
			this.baseTemperature = switch (type) {
				case DESERT -> desertTemperature(body.orbit() == null ? 1 : PlanetType.warmth(body));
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
		this.polarCold = type == PlanetType.DESERT ? DESERT_POLAR_COLD : type == PlanetType.OCEAN ? OCEAN_POLAR_COLD : 0;
		this.temperatureSpread = type == PlanetType.OCEAN ? OCEAN_SPREAD : SPREAD;
	}

	/** A desert world's overall temperature, by its warmth (see {@link #DESERT_MILD}). */
	static double desertTemperature(double warmth) {
		return Math.clamp((warmth - DESERT_MILD) * DESERT_SLOPE, DESERT_COLDEST, DESERT_HOTTEST);
	}

	/** How much warmer (or colder, negative) a point of the surface is for its latitude: none on worlds without poles in their climate. */
	double latitudeShift(double sx, double sy, double sz) {
		if (polarCold == 0) {
			return 0;
		}

		double s = PlanetTerrain.latitude(sx, sy, sz);
		return EQUATOR_WARMTH * (1 - smoothstep(0, 0.5, s)) - polarCold * smoothstep(POLAR_FROM, POLAR_FULL, s);
	}

	/**
	 * Whether a point of a desert's surface is in one of its polar caps of ice: nearer a pole than its
	 * caps reach (further the colder the desert, see {@link #CAP_COLDEST}), the edge wandering in and out.
	 */
	boolean capped(double sx, double sy, double sz) {
		double coldness = Math.clamp((baseTemperature - DESERT_COLDEST) / (DESERT_HOTTEST - DESERT_COLDEST), 0, 1);
		double edge = CAP_COLDEST + (CAP_HOTTEST - CAP_COLDEST) * coldness;
		double wander = CAP_WANDERS * 2 * temperatureNoise.fbm(sx / climateScale, sy / climateScale, sz / climateScale, 2);
		return PlanetTerrain.latitude(sx, sy, sz) > edge + wander;
	}

	private static double smoothstep(double from, double to, double x) {
		double t = Math.clamp((x - from) / (to - from), 0, 1);
		return t * t * (3 - 2 * t);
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
		return baseTemperature + temperatureSpread * temperatureNoise.fbm(sx / climateScale, sy / climateScale, sz / climateScale, 2) + latitudeShift(sx, sy, sz);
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

		if (type == PlanetType.DESERT) {
			return chooseDesert(t, humidity(sx, sy, sz), ground, amplitude, steep, capped(sx, sy, sz));
		}

		PlanetBiome biome = choose(t, humidity(sx, sy, sz), ground, amplitude, steep);
		// An ocean world's deep seas are the game's deep oceans.
		return type == PlanetType.OCEAN && ground < -DEEP_SEA * amplitude ? deep(biome) : biome;
	}

	/** The deep kind of an ocean biome (a warm sea's deep kind is the lukewarm one's, as the game has no deep warm ocean). */
	static PlanetBiome deep(PlanetBiome biome) {
		return switch (biome) {
			case FROZEN_OCEAN -> PlanetBiome.DEEP_FROZEN_OCEAN;
			case COLD_OCEAN -> PlanetBiome.DEEP_COLD_OCEAN;
			case OCEAN -> PlanetBiome.DEEP_OCEAN;
			case LUKEWARM_OCEAN, WARM_OCEAN -> PlanetBiome.DEEP_LUKEWARM_OCEAN;
			default -> biome;
		};
	}

	/** The biome for any point of a body (body coordinates), including the cave biomes deep underground. */
	public PlanetBiome biomeAt(double bx, double by, double bz) {
		if (waste != null) {
			// A frozen world's life is all in its caverns.
			if (caverns != null) {
				return !caverns.isCavernZone(bx, by, bz) ? waste : caverns.isSeaZone(bx, by, bz) ? PlanetBiome.WARM_OCEAN : PlanetBiome.LUSH_CAVES;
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

	/** The game's climate values at a place on land, and where it falls among a biome table's regions (0 to 1). */
	public record LandClimate(net.minecraft.world.level.biome.Climate.TargetPoint target, double region) {
	}

	/** Weirdness this close to 0 is the game's river valleys: kept away from (OuterCraft makes no rivers). */
	static final double VALLEYS = 0.08;

	/**
	 * For biome mods ({@link ModdedBiomes}): the game's climate values at a point of a living world's
	 * land (body coordinates). Temperature and humidity are the planet's own (cooled by height); how far
	 * inland and how worn down follow the ground's height (low and flat by the sea, high and rugged on the
	 * peaks); weirdness, which picks a biome's variants, is a noise of its own. Null where the planet keeps
	 * its own biome: lifeless and desert worlds, seas and shores, and deep underground.
	 */
	public @Nullable LandClimate landClimate(double bx, double by, double bz) {
		if (waste != null || type == PlanetType.DESERT) {
			return null;
		}

		double height = CubeFace.height(bx, by, bz);
		int r = body.halfWidth();
		double k = r / Math.max(height, 1e-9);
		double sx = bx * k, sy = by * k, sz = bz * k;
		int ground = terrain.heightAt(sx, sy, sz);

		if (ground < PlanetTerrain.SEA_LEVEL_OFFSET || r + ground - height >= CAVE_BIOME_DEPTH) {
			return null;
		}

		double t = temperature(sx, sy, sz) - COOLING_PER_BLOCK / body.scale() * Math.max(0, ground);
		double h = humidity(sx, sy, sz);
		int amplitude = body.terrainAmplitude();
		double rise = amplitude > 0 ? Math.clamp(ground / (PEAKS * amplitude), 0, 1) : 0;
		double continentalness = 0.05 + 0.5 * rise;
		double erosion = 0.6 - 1.4 * rise;
		double odd = Math.clamp(1.5 * oddNoise.fbm(sx / (0.8 * climateScale), sy / (0.8 * climateScale), sz / (0.8 * climateScale), 2), -1, 1);
		double weirdness = odd >= 0 ? VALLEYS + (1 - VALLEYS) * odd : -VALLEYS + (1 - VALLEYS) * odd;
		double region = Math.clamp(0.5 + 0.8 * regionNoise.fbm(sx / (2.5 * climateScale), sy / (2.5 * climateScale), sz / (2.5 * climateScale), 2), 0, 1);
		return new LandClimate(net.minecraft.world.level.biome.Climate.target((float) Math.clamp(t, -1, 1), (float) Math.clamp(h, -1, 1), (float) continentalness, (float) erosion, 0,
				(float) weirdness), region);
	}

	/**
	 * A desert world's biome. Where it is cold (most of most deserts), rusty cold desert, as Mars is;
	 * where warm, sand and badlands below, savanna where it is least dry; up high, bare rock and eroded
	 * badlands or cold desert. Its few seas are frozen at the poles and cold or warm elsewhere by the
	 * temperature. At the poles, caps of ice ({@link #capped}). Height cools it, but never into meadows or woods; the air
	 * is too dry for snow on any but the coldest peaks.
	 */
	static PlanetBiome chooseDesert(double t, double h, int ground, int amplitude, boolean steep, boolean capped) {
		if (ground < PlanetTerrain.SEA_LEVEL_OFFSET - 2) {
			return t < -0.45 ? PlanetBiome.FROZEN_OCEAN : t < 0.2 ? PlanetBiome.COLD_OCEAN : t < 0.6 ? PlanetBiome.LUKEWARM_OCEAN : PlanetBiome.WARM_OCEAN;
		}

		// (Peaks first: a cold desert's highest peaks take snow even far from the poles, but its caps are the poles'.)
		if (amplitude > 0 && ground >= PEAKS * amplitude) {
			return t < DESERT_SNOW ? PlanetBiome.SNOWY_SLOPES : PlanetBiome.STONY_PEAKS;
		}

		if (capped) {
			return PlanetBiome.ICE_SPIKES;
		}

		boolean cold = t < DESERT_COLD;

		if (amplitude > 0 && ground >= SLOPES * amplitude || ground >= Math.max(10, 0.7 * amplitude)) {
			return steep ? PlanetBiome.STONY_PEAKS : cold ? PlanetBiome.COLD_DESERT : PlanetBiome.BADLANDS;
		}

		if (cold) {
			return PlanetBiome.COLD_DESERT;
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
