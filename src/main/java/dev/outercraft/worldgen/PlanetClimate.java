package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import net.minecraft.world.level.biome.Climate;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.physics.GravityField;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetGenerator;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Spin;
import dev.outercraft.universe.Universe;

/**
 * Which biome is where on a body, as pure math (no Minecraft types), so that the server's world
 * generation and a client drawing the planet from afar agree.
 *
 * <p>Like the ground's shape, temperature and humidity come from noise sampled in the body's own 3D
 * space, so biomes run on over cube edges. A planet's overall warmth and wetness come from its
 * {@link PlanetTraits}: living worlds are mild (a little warmer or cooler by their distance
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
	private static final double MILD_DISTANCE = GravityField.HOME_ORBIT_RADIUS;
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

	/** Shared climate, by body and terrain recipe (Cradle's body is the same whether its world's rules give it one or not). */
	private record Key(BodySpec body, @Nullable TerrainRecipe recipe, WorldLook look) {
	}

	private static final Map<Key, PlanetClimate> CACHE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private final BodySpec body;
	private final PlanetTerrain terrain;
	private final WorldLook look;
	/** Land shaped by the game's own recipe (Phase 8b), whose biomes are the game's own table's, from the same climate; else null. */
	private final @Nullable GroundDensity vanilla;
	private final Noise3 temperatureNoise, humidityNoise, caveNoise;
	/** For biome mods ({@link ModdedBiomes}): the game's "weirdness" (which variant of a biome), and which region of their table. */
	private final Noise3 oddNoise, regionNoise;
	private final double baseTemperature, baseHumidity;
	/** What the planet is like; null for moons and the star. */
	private final @Nullable PlanetTraits world;
	/** A desert's climate ({@link PlanetTraits#dry}); an ocean world's ({@link PlanetTraits#oceanWorld}). */
	private final boolean dry, oceanWorld;
	/** The lifeless ground of moons and lifeless types of planet (see {@link #wasteOf}), or null for living worlds. */
	private final @Nullable PlanetBiome waste;
	/**
	 * A locked world's way to its star (Phase 8f, {@link PlanetTraits.Feature#LOCKED}), a unit vector in body coordinates: the
	 * middle of its day side, scorched, the far side frozen, a livable ring between; null for worlds that turn.
	 */
	private final @Nullable Vector3d sunward;
	/**
	 * How thick its life is (Phase 8g): by its traits' life where thinner or richer than Cradle's, the share of its land where
	 * woods are thinned (negative) or thickened (positive), by {@link #lifeNoise}; 0 for worlds as lively as Cradle.
	 */
	private final double liveliness;
	private final Noise3 lifeNoise;
	/** Whether its woods are fungi (Phase 8f, {@link PlanetTraits.Feature#FUNGAL}). */
	private final boolean fungal;
	/** A frozen world's caverns, else null. */
	private final @Nullable FrozenCaverns caverns;
	/**
	 * Whether the caverns' biomes are only under the ground: on a world with no seas in its low land, which may lie deeper than the caverns'
	 * top. Since {@link dev.outercraft.universe.SystemGenerator#RULES_VARIED}; before, a dry hollow world's valleys were lush caves under the open sky.
	 */
	private final boolean cavernsUnderGround;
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
		PlanetTraits world = body.kind() == BodySpec.Kind.PLANET ? universe.traits(body) : null;
		return CACHE.computeIfAbsent(new Key(body, world == null ? null : world.terrain(), universe.look(body)),
				key -> new PlanetClimate(key.body(), starDistance(universe, key.body()), key.look()));
	}

	/** How far the body (or, for a moon, its planet; for twin planets, the pair) is from the star on average. */
	static double starDistance(Universe universe, BodySpec body) {
		BodySpec planet = universe.aroundStar(body);
		return planet.orbit() == null ? MILD_DISTANCE * body.scale() * body.orbits() : planet.orbit().semiMajorAxis();
	}

	PlanetClimate(BodySpec body, double starDistance) {
		this(body, starDistance, WorldLook.NATURAL);
	}

	PlanetClimate(BodySpec body, double starDistance, WorldLook look) {
		this.body = body;
		this.look = look;
		this.terrain = PlanetTerrain.of(body);
		this.vanilla = terrain.density() != null && terrain.density().isVanilla() ? terrain.density() : null;
		this.temperatureNoise = new Noise3(body.seed() ^ 0x7E3F_A11CL);
		this.humidityNoise = new Noise3(body.seed() ^ 0x4D1D_17E5L);
		this.caveNoise = new Noise3(body.seed() ^ 0x0CA7_E5B1L);
		this.oddNoise = new Noise3(body.seed() ^ 0x0DD5_3A17L);
		this.regionNoise = new Noise3(body.seed() ^ 0x2E61_0B5DL);
		this.world = body.kind() == BodySpec.Kind.PLANET ? PlanetTraits.of(body) : null;
		this.dry = world != null && world.dry();
		this.fungal = world != null && world.has(PlanetTraits.Feature.FUNGAL);
		this.lifeNoise = new Noise3(body.seed() ^ 0x11FE_5EEDL);
		double life = world == null || world.lifeless() || body.isCradle() ? (THIN_LIFE + RICH_LIFE) / 2 : world.life();
		this.liveliness = life < THIN_LIFE ? -Math.min(1, (THIN_LIFE - life) / LIFE_SPREAD) : life > RICH_LIFE ? Math.min(1, (life - RICH_LIFE) / LIFE_SPREAD) : 0;
		this.sunward = world != null && world.has(PlanetTraits.Feature.LOCKED) ? sunward(body) : null;
		this.oceanWorld = world != null && world.oceanWorld();
		double byDistance = 0.15 + 0.9 * Math.log(MILD_DISTANCE * body.scale() * body.orbits() / Math.max(1, starDistance));

		// (By its star's light too, since RULES_VARIED: before, a mild world far out round a bright star was as cold as one there round home's.)
		if (world != null && world.terrain() != null && world.terrain().variety() != null) {
			byDistance = 0.15 + 0.9 * 2 * Math.log(world.warmth());
		}

		// Each planet a little wetter or drier than the next; the home planet exactly in between.
		double bySeed = body.isCradle() ? 0 : (((body.seed() >>> 20) & 0xFF) / 255.0 - 0.5) * 0.6;

		if (world == null) {
			this.baseTemperature = byDistance;
			this.baseHumidity = bySeed;
		} else {
			// Living worlds are mild, a little warmer or cooler by distance; deserts by their warmth, frozen worlds cold. A world
			// between (Phase 8) is between: so much a desert's, so much a frozen world's, the rest a living or a dead one's.
			double rest = Math.max(0, 1 - world.dryness() - world.ice());
			double other = !world.lifeless() ? 0.15 + 0.5 * (byDistance - 0.15) : byDistance;
			this.baseTemperature = world.dryness() * desertTemperature(body.orbit() == null ? 1 : world.warmth()) + world.ice() * FROZEN_WARMTH + rest * other;
			this.baseHumidity = world.dryness() * DESERT_HUMIDITY + (1 - world.dryness()) * (bySeed + 0.2 * world.oceanic());
		}

		this.waste = body.kind() == BodySpec.Kind.MOON ? PlanetBiome.BARREN : wasteOf(world);
		this.caverns = world != null && world.has(PlanetTraits.Feature.FROZEN_CAVERNS) ? FrozenCaverns.of(body, world.has(PlanetTraits.Feature.HOLLOW)) : null;
		this.cavernsUnderGround = caverns != null && !terrain.hasSeas() && world.terrain() != null && world.terrain().variety() != null;
		this.sulfur = world != null && world.has(PlanetTraits.Feature.SULFUR_CAVES) ? SulfurCaves.of(body) : null;
		this.climateScale = CLIMATE_SCALE * Math.sqrt(body.scale());
		double dryness = world == null ? 0 : world.dryness(), oceanic = world == null ? 0 : world.oceanic();
		this.polarCold = dryness * DESERT_POLAR_COLD + (1 - dryness) * oceanic * OCEAN_POLAR_COLD;
		this.temperatureSpread = oceanic * OCEAN_SPREAD + (1 - oceanic) * SPREAD;
	}

	/** A desert world's overall temperature, by its warmth (see {@link #DESERT_MILD}). */
	static double desertTemperature(double warmth) {
		return Math.clamp((warmth - DESERT_MILD) * DESERT_SLOPE, DESERT_COLDEST, DESERT_HOTTEST);
	}

	/**
	 * A locked world's day side is hotter by up to the first value at the point under its star, its night side colder by up to
	 * the second at the far point; the ring between, from the given cosines of the angle from the star on, is as warm as the
	 * world is.
	 */
	static final double LOCKED_DAY = 1.3, LOCKED_NIGHT = 1.6, LOCKED_DAY_FROM = 0.25, LOCKED_NIGHT_FROM = 0.1;
	/** How much of {@link #lockedShift} a vanilla-shaped world's temperature (the game's own, -1 to 1) takes. */
	static final double LOCKED_VANILLA = 0.7;

	/** The way from a locked world's middle to the point under its star, as its spin keeps {@link dev.outercraft.universe.PlanetGenerator#lockedFace} toward it. */
	public static Vector3d sunward(BodySpec body) {
		CubeFace face = PlanetGenerator.lockedFace(body);
		Vector3d n = new Vector3d(face.normalX(), face.normalY(), face.normalZ());
		Vector3dc axis = Spin.AXIS;
		return n.fma(-n.dot(axis), axis).normalize();
	}

	/** The cosine of the angle between a point of a locked world's surface and the point under its star: 1 there, -1 at the far point. */
	private double towardStar(double sx, double sy, double sz) {
		double length = Math.sqrt(sx * sx + sy * sy + sz * sz);
		return length == 0 ? 0 : (sx * sunward.x + sy * sunward.y + sz * sunward.z) / length;
	}

	/** How much warmer (or colder, negative) a point of a locked world is for how near under its star it is. */
	private double lockedShift(double sx, double sy, double sz) {
		double c = towardStar(sx, sy, sz);
		return LOCKED_DAY * smoothstep(LOCKED_DAY_FROM, 1, c) - LOCKED_NIGHT * smoothstep(LOCKED_NIGHT_FROM, 1, -c);
	}

	/** Whether it is a locked world (Phase 8f): one face always to its star. */
	public boolean locked() {
		return sunward != null;
	}

	/**
	 * How much warmer (or colder, negative) a point of the surface is for its latitude: none on worlds without poles in their
	 * climate. On a locked world, for how near under its star it is.
	 */
	double latitudeShift(double sx, double sy, double sz) {
		if (sunward != null) {
			return lockedShift(sx, sy, sz);
		}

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
		// A locked desert's one cap is round the point farthest from its star.
		double s = sunward != null ? (1 - towardStar(sx, sy, sz)) / 2 : PlanetTerrain.latitude(sx, sy, sz);
		return s > edge + wander;
	}

	private static double smoothstep(double from, double to, double x) {
		double t = Math.clamp((x - from) / (to - from), 0, 1);
		return t * t * (3 - 2 * t);
	}

	/**
	 * The ground of a lifeless planet, where nothing lives: under poisonous haze red dust and rock,
	 * frozen worlds snow and ice, gas giants cloud, the rest bare rock; null for living worlds.
	 */
	public static @Nullable PlanetBiome wasteOf(@Nullable PlanetTraits world) {
		if (world == null || !world.lifeless()) {
			return null;
		}

		return world.hazy() ? PlanetBiome.RED_WASTE : world.frozen() ? PlanetBiome.FROZEN_WASTE : world.giant() ? PlanetBiome.CLOUD_DECK : PlanetBiome.BARREN;
	}

	/** {@link #wasteOf(PlanetTraits)} of a kind of world. */
	public static @Nullable PlanetBiome wasteOf(@Nullable PlanetType type) {
		return wasteOf(type == null ? null : type.traits());
	}

	public BodySpec body() {
		return body;
	}

	/** What a frozen world's ground is of; null where it is snow, or not frozen. */
	public @Nullable FrostGround frost() {
		FrostGround ground = FrostGround.of(body, world);
		return ground == null || ground.kind() == TerrainRecipe.Frost.SNOW ? null : ground;
	}

	/** How the world looks: what its ground, plants and water are colored by. */
	public WorldLook look() {
		return look;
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
		return dry ? Math.min(h, DESERT_WETTEST) : h;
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

		if (vanilla != null) {
			return living(vanillaBiome(sx, sy, sz), sx, sy, sz);
		}

		double t = temperature(sx, sy, sz) - COOLING_PER_BLOCK / body.scale() * Math.max(0, ground);
		int amplitude = body.terrainAmplitude();
		// Only mountainsides ask how steep they are: it takes a few more samples of the ground.
		boolean steep = amplitude > 0 && ground >= SLOPES * amplitude && terrain.steepness(sx, sy, sz) >= STEEP;

		if (dry) {
			return chooseDesert(t, humidity(sx, sy, sz), ground, amplitude, steep, capped(sx, sy, sz));
		}

		PlanetBiome biome = choose(t, humidity(sx, sy, sz), ground, amplitude, steep);
		// An ocean world's deep seas are the game's deep oceans.
		biome = oceanWorld && ground < -DEEP_SEA * amplitude ? deep(biome) : biome;
		return living(biome, sx, sy, sz);
	}

	/** The biome the game's own table puts at a point of the cube's surface, from the climate its land is shaped by. */
	private PlanetBiome vanillaBiome(double sx, double sy, double sz) {
		float[] climate = vanilla.climateAt(sx, sy, sz);
		// A locked world's day side is hot and its night side frozen, whatever its land.
		float temperature = climate[GroundDensity.TEMPERATURE] + (sunward == null ? 0 : (float) (LOCKED_VANILLA * lockedShift(sx, sy, sz)));
		var key = VanillaShape.biome(temperature, climate[GroundDensity.VEGETATION], climate[GroundDensity.CONTINENTS],
				climate[GroundDensity.EROSION], climate[GroundDensity.RIDGES]);
		PlanetBiome biome = PlanetBiome.byKey(key);
		return biome != null ? biome : PlanetBiome.PLAINS;
	}

	/** Life thinner than the first value thins a world's woods, richer than the second thickens them, fully this much past it (Phase 8g). */
	static final double THIN_LIFE = 0.75, RICH_LIFE = 1.15, LIFE_SPREAD = 0.35;

	/** A biome as its world's life has it: woods thinned or thickened in places (Phase 8g), then fungi for trees on a fungal world. */
	private PlanetBiome living(PlanetBiome biome, double sx, double sy, double sz) {
		if (liveliness != 0) {
			double scale = 1.5 * climateScale, here = Math.clamp(0.5 + 0.8 * lifeNoise.fbm(sx / scale, sy / scale, sz / scale, 2), 0, 1);

			if (here <= Math.abs(liveliness)) {
				biome = liveliness < 0 ? thinned(biome) : thickened(biome);
			}
		}

		return fungal ? fungal(biome) : biome;
	}

	/** Where a world's life is thin: fewer trees, plains for woods, sparse jungle for jungle. */
	static PlanetBiome thinned(PlanetBiome biome) {
		return switch (biome) {
			case FOREST, BIRCH_FOREST, FLOWER_FOREST, TAIGA, SUNFLOWER_PLAINS -> PlanetBiome.PLAINS;
			case DARK_FOREST, PALE_GARDEN, DAPPLED_FOREST -> PlanetBiome.FOREST;
			case OLD_GROWTH_BIRCH_FOREST -> PlanetBiome.BIRCH_FOREST;
			case OLD_GROWTH_SPRUCE_TAIGA, OLD_GROWTH_PINE_TAIGA -> PlanetBiome.TAIGA;
			case SNOWY_TAIGA, GROVE -> PlanetBiome.SNOWY_PLAINS;
			case JUNGLE, BAMBOO_JUNGLE -> PlanetBiome.SPARSE_JUNGLE;
			case SPARSE_JUNGLE -> PlanetBiome.SAVANNA;
			case CHERRY_GROVE, WINDSWEPT_FOREST -> PlanetBiome.MEADOW;
			case MANGROVE_SWAMP -> PlanetBiome.SWAMP;
			default -> biome;
		};
	}

	/** Where a world's life is rich: old-growth woods, jungle for sparse jungle, flowers and cherry groves. */
	static PlanetBiome thickened(PlanetBiome biome) {
		return switch (biome) {
			case PLAINS -> PlanetBiome.FOREST;
			case SUNFLOWER_PLAINS -> PlanetBiome.FLOWER_FOREST;
			case FOREST -> PlanetBiome.DARK_FOREST;
			case BIRCH_FOREST -> PlanetBiome.OLD_GROWTH_BIRCH_FOREST;
			case TAIGA -> PlanetBiome.OLD_GROWTH_SPRUCE_TAIGA;
			case SNOWY_PLAINS -> PlanetBiome.SNOWY_TAIGA;
			case SPARSE_JUNGLE -> PlanetBiome.JUNGLE;
			case JUNGLE -> PlanetBiome.BAMBOO_JUNGLE;
			case MEADOW -> PlanetBiome.CHERRY_GROVE;
			case SWAMP -> PlanetBiome.MANGROVE_SWAMP;
			default -> biome;
		};
	}

	/**
	 * What a biome is on a fungal world (Phase 8f): its woods are fungal forests, its open grassland mushroom fields; snow,
	 * sand, rock and water stay as they are.
	 */
	static PlanetBiome fungal(PlanetBiome biome) {
		return switch (biome) {
			case FOREST, FLOWER_FOREST, BIRCH_FOREST, OLD_GROWTH_BIRCH_FOREST, DARK_FOREST, PALE_GARDEN, DAPPLED_FOREST, CHERRY_GROVE, TAIGA,
					OLD_GROWTH_SPRUCE_TAIGA, OLD_GROWTH_PINE_TAIGA, WINDSWEPT_FOREST, JUNGLE, SPARSE_JUNGLE, BAMBOO_JUNGLE, SWAMP, MANGROVE_SWAMP ->
				PlanetBiome.FUNGAL_FOREST;
			case PLAINS, SUNFLOWER_PLAINS, MEADOW, SAVANNA, SAVANNA_PLATEAU, WINDSWEPT_SAVANNA -> PlanetBiome.MUSHROOM_FIELDS;
			default -> biome;
		};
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
				return !caverns.isCavernZone(bx, by, bz) || cavernsUnderGround && !terrain.isUnder(bx, by, bz, FrozenCaverns.ROOF - 4) ? waste
						: caverns.isSeaZone(bx, by, bz) ? PlanetBiome.WARM_OCEAN : PlanetBiome.LUSH_CAVES;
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
		// So deep that it is underground wherever the ground is: a cave biome there needs nothing of the surface over it.
		boolean deep = r - terrain.maxDepth() - height >= CAVE_BIOME_DEPTH;
		PlanetBiome cave = deep ? caveBiomeAt(bx, by, bz) : null;

		if (cave != null) {
			return cave;
		}

		double k = r / Math.max(height, 1e-9);
		double sx = bx * k, sy = by * k, sz = bz * k;
		int ground = terrain.heightAt(sx, sy, sz);

		if (!deep && r + ground - height >= CAVE_BIOME_DEPTH) {
			cave = caveBiomeAt(bx, by, bz);
		}

		return cave != null ? cave : surfaceBiomeAt(sx, sy, sz, ground);
	}

	/** The cave biome deep under a living world's ground, or null where the surface's goes on down. */
	private @Nullable PlanetBiome caveBiomeAt(double bx, double by, double bz) {
		double c = caveNoise.fbm(bx / CAVE_BIOME_SCALE, by / CAVE_BIOME_SCALE, bz / CAVE_BIOME_SCALE, 2);
		return c > 0.22 ? PlanetBiome.LUSH_CAVES : c < -0.22 ? PlanetBiome.DRIPSTONE_CAVES : null;
	}

	/** The game's climate values at a place on land, and where it falls among a biome table's regions (0 to 1). */
	public record LandClimate(Climate.TargetPoint target, double region) {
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
		if (waste != null || dry) {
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
		return new LandClimate(Climate.target((float) Math.clamp(t, -1, 1), (float) Math.clamp(h, -1, 1), (float) continentalness, (float) erosion, 0,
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
