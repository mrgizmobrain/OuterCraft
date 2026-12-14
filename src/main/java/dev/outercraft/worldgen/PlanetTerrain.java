package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetType;

/**
 * The shape of one planet's ground, as pure math (no Minecraft types).
 *
 * <p>The ground is one solid, measured from the planet's center. For every point of the cube's
 * surface there is a height ({@link #heightAt}): how far the ground stands above the nominal surface
 * in that direction, or below it. A block cell is ground when its height above the center, measured
 * the cube's way (its largest coordinate, see {@link CubeFace#height}), is less than the nominal
 * surface plus the height in its own direction ({@link #isGround}). On planets water fills what is not ground up
 * to one block under the nominal surface, measured the same way. Each face holds only the cells it
 * owns, and asks the same question of the same function, so neighboring faces always agree: a hill
 * that reaches an edge carries on over it as a locally bigger cube, with a crisp corner on top, and a
 * valley or lake as a locally smaller one.
 *
 * <p>The heights come from 3D noise sampled at the point on the cube's surface, so the pattern runs
 * on over the edges with no seam. Moons have hills, dark seas and craters ({@link CraterField}), and
 * hold no water on their surface; an icy moon is smooth young ice with few craters, crossed by the
 * ridges of its cracks, with mounds round its geysers ({@link IcyMoon}); a volcanic moon keeps almost
 * no craters and has volcanoes ({@link VolcanoField}), as hothouses do, with lakes of lava in their
 * craters ({@link #lavaTop}). Planets have landforms in layers:
 * continents and ocean basins (a share of the surface by the planet's type: a third on Cradle, most of
 * an ocean world, little of a desert), the hills over them, and well inland
 * mountain ranges, which stand lower toward the edges of faces (see {@link #RANGE_STEEPEST}). Toward
 * the cube's corners, which reach farthest from the center, heights are eased in under the build
 * limit with room to spare, and the highest peaks under {@link #PEAK_LIMIT} hills' heights.
 *
 * <p>An ocean world's little land is scattered in archipelagos over deeper seas; a desert's plains
 * have fields of dunes, their crests running from pole to pole ({@link #latitude}).
 *
 * <p>A hothouse's basins hold seas of lava instead of water. Scorched worlds, airless like moons,
 * keep every crater they are hit by: theirs are stamped over their landforms, fewer on the smooth
 * plains of their basins ({@link #sea}).
 *
 * <p>Gas giants have no ground: their "ground" is the top of their deck of cloud, the same height all
 * over (what they are really made of is {@link GiantClouds}).
 *
 * <p>Within one face's map the ground is kept as a heightfield: {@link #groundOffset} gives the top
 * of each column. Columns past the edge of the face's square, whose cells lean out over the
 * neighboring face, have ground only where a hill reaches over the edge.
 */
public final class PlanetTerrain {
	/** The column holds no ground at all: it is past the face's edge, where no hill reaches. */
	public static final int NO_GROUND = Integer.MIN_VALUE;

	/** Water fills empty space below this many blocks relative to the nominal surface. */
	public static final int SEA_LEVEL_OFFSET = -1;

	/** How fine the hills are at 1x; in bigger worlds they are wider in proportion, so a planet looks the same, only bigger. */
	private static final double BASE_FREQUENCY = 1.0 / 72.0;
	private static final int OCTAVES = 4;
	/** Moons: lifts the average ground slightly so most of a face is land rather than lake. */
	private static final double LAND_BIAS = 0.18;

	// Planets' landforms. Heights are in hills' heights (the body's terrain amplitude). How far inland a
	// point is comes in units of the continent noise's spread over the planet, so the widths below
	// read alike on every planet.
	/** How far apart continents are, in the planet's own half-widths, so every planet has a few whatever its size. */
	private static final double CONTINENT_SPACING = 1.5;
	/** An ocean world's: its land is in many small islands rather than a few continents. */
	private static final double ARCHIPELAGO_SPACING = 0.55;
	private static final int CONTINENT_OCTAVES = 5;
	/** The share of a planet's surface that is ocean, on Cradle and other temperate worlds. */
	static final double OCEAN_SHARE = 1.0 / 3;

	/**
	 * The share of a planet's surface that is ocean basin, by its type: most of an ocean world, little
	 * of a desert; frozen worlds' seas are smaller than Cradle's. A hothouse's basins hold lava; dry worlds' are low ground.
	 */
	static double oceanShare(@Nullable PlanetType type) {
		return type == null ? OCEAN_SHARE : switch (type) {
			case OCEAN -> 0.85;
			case DESERT -> 0.12;
			case FROZEN -> 0.25;
			case SCORCHED -> 0.2;
			case HOTHOUSE -> 0.3;
			default -> OCEAN_SHARE;
		};
	}
	/** The continent noise is sampled at this many points along each side of each face to find the coast. */
	private static final int COAST_SAMPLES = 48;
	/** Below the coast: a shallow shelf, then a slope down to the basin floor. */
	private static final double SHELF_WIDTH = 0.25, BASIN_WIDTH = 1.3, SHELF_DEPTH = 0.3, BASIN_DEPTH = 2.0;
	/** An ocean world's basins are deeper, and so is the deepest sea floor it may have. */
	private static final double DEEP_BASIN_DEPTH = 3.0, DEEP_DEPTH_LIMIT = 3.4;
	/**
	 * Desert dunes: how high their crests stand at 1x (taller in bigger worlds by the square root of the
	 * size), how far apart they are, over what length they bend, and how big their fields are, in
	 * blocks at 1x.
	 */
	private static final double DUNE_HEIGHT = 6, DUNE_SPACING = 22, DUNE_LENGTH = 90, DUNE_FIELDS = 160;
	/** How far the crests bend from running straight pole to pole, in radians of the wave. */
	private static final double DUNE_BEND = 4;
	/** Above it: land rises to its full height and full hills this far inland. */
	private static final double INLAND = 0.6, LAND_RISE = 0.35;
	/** How strong the hills are where the land meets the sea, and on the sea floor. */
	private static final double COAST_HILLS = 0.45;
	/** Mountain ranges start this far inland and are full height from the second value on. */
	private static final double RANGES_FROM = 0.3, RANGES_FULL = 0.9;
	/**
	 * Ranges run in belts along the lines where a slow noise (as slow as the continents) crosses zero;
	 * a belt reaches this far either side, in units of that noise's spread.
	 */
	private static final double BELT_WIDTH = 1.3;
	/** How far apart the ridges within a range are at 1x, in blocks (wider in bigger worlds, like the hills). */
	private static final double RIDGE_SPACING = 90;
	/** How much ridges' crests are rounded off (the square of the noise value over which they round). */
	private static final double CREST_ROUNDING = 0.0025;
	/** The highest a range rises, and the share of that its whole belt is lifted before ridges and peaks. */
	private static final double RANGE_HEIGHT = 2.8, MASSIF = 0.3;
	/**
	 * About the steepest a full-height range gets, rising per block. A face's columns lean outward from
	 * the center (each cell is ground or not by the ground's height in its own direction), the more so
	 * the farther from the face's middle: a block column {@code d} blocks out from it crosses the
	 * ground's directions {@code d / halfWidth} blocks inward per block it rises. Ground rising inward
	 * more steeply than that would come out as a sheer wall, or hang over air where no heightfield can
	 * hold it. So ranges are lowered in proportion away from the middle of a face: full within about 0.4
	 * of its half-width of it, about 0.4 as high at the edges, so their slopes stay within reach.
	 */
	private static final double RANGE_STEEPEST = 2.4;
	/** Peaks are eased in under this many hills' heights; the deepest ocean floor is cut off at this many. */
	static final double PEAK_LIMIT = 3.2, DEPTH_LIMIT = 2.4;

	/** Moons' dark seas: how far apart, in the moon's half-widths; how low (in hills' heights); and how much of the hills remain in them. */
	private static final double DARK_SEA_SPACING = 1.3, DARK_SEA_LEVEL = -0.45, DARK_SEA_HILLS = 0.3;
	/** A scorched world's smooth plains: from this far out into a basin (in continent-noise units past the coast), wholly from the second. */
	private static final double SMOOTH_PLAINS_FROM = 0.05, SMOOTH_PLAINS_FULL = 0.3;

	/**
	 * On the home planet, the middle of its top face (where players first appear) is on a continent,
	 * this far inland, and so is all the ground within the given share of the half-width of it: the
	 * continents are shifted until that is so.
	 */
	private static final double SPAWN_LOW = 0.2, SPAWN_HIGH = 0.6, SPAWN_AREA = 0.12;
	/** Mountains there rise no higher than this many hills' heights. */
	private static final double SPAWN_FOOTHILLS = 0.4;
	/** How many shifts of the continents are tried at most before settling for the best. */
	private static final int SPAWN_TRIES = 128;

	/** The ground stays at least this far inside the build limit, even at the cube's corners. */
	static final double BUILD_MARGIN = 16;
	/** Over the top quarter of the room up to that, heights are eased in rather than cut off. */
	private static final double EASED_SHARE = 0.25;

	private static final Map<BodySpec, PlanetTerrain> CACHE = new ConcurrentHashMap<>();

	private final BodySpec body;
	private final Noise3 noise, continents, ridges, belts, duneCrests, duneFields;
	private final double frequency, continentFrequency, ridgeFrequency;
	/** How deep the basins' floors lie, and the deepest any sea floor goes, in hills' heights: deeper on ocean worlds. */
	private final double basinDepth, depthLimit;
	/** A desert world: fields of dunes on its plains ({@link #dunes}). */
	private final boolean dunes;
	/** The continent noise's value at the coast, and how much it spreads over the planet. */
	private double coast, spread;
	/** Where in the continent noise this planet's continents are taken from (in the noise's own units). */
	private double shiftX, shiftY, shiftZ;
	/** Planets have continents, seas and mountains; moons dark seas of old lava and craters; the star plain ground. */
	private final boolean landforms, home;
	/** A gas giant: its ground is the top of its deck of cloud, the same height everywhere (see {@link GiantClouds}). */
	private final boolean flat;
	/** Only planets hold seas, and only those of types with liquid water or lava; a moon's hollows and craters stay dry. */
	private final boolean seas;
	/** A hothouse: its seas are lava. */
	private final boolean lavaSeas;
	/** A star: its ground is its lava sea's floor, and its outcrops ({@link StarGround}). */
	private final boolean star;
	/** A planet that keeps its craters (a scorched world). */
	private final boolean cratered;
	/** The share of the planet's surface that is ocean basin. */
	private final double oceanShare;
	/** A moon's dark seas, as a slow noise. */
	private final Noise3 darkSeas;
	/** A moon's craters, else null. */
	private final @Nullable CraterField craters;
	/** An icy moon's crust, cracks, geysers and hidden ocean, else null. */
	private final @Nullable IcyMoon icy;
	/** A volcanic moon's or a hothouse's volcanoes, else null. */
	private final @Nullable VolcanoField volcanoes;
	private final int r;
	/** How far from the center the top of the ground may reach. */
	private final double reach;
	/** The highest the ground may rise anywhere, eased in under (before the build limit's own easing at the corners). */
	private final double riseLimit;
	/** The most the ground rises above the nominal surface anywhere, and falls below it. */
	private final int maxRise, maxDepth;

	/** Shared, thread-safe terrain for a body. World generation calls this from worker threads. */
	public static PlanetTerrain of(BodySpec body) {
		return CACHE.computeIfAbsent(body, PlanetTerrain::new);
	}

	public PlanetTerrain(BodySpec body) {
		this.body = body;
		this.noise = new Noise3(body.seed());
		this.continents = new Noise3(body.seed() ^ 0x5EA5_C0A5_7L);
		this.ridges = new Noise3(body.seed() ^ 0x7177_E5L);
		this.belts = new Noise3(body.seed() ^ 0x4A26_E5L);
		this.frequency = BASE_FREQUENCY / body.scale();
		this.r = body.halfWidth();
		this.landforms = body.kind() == BodySpec.Kind.PLANET;
		this.home = landforms && body.isCradle();
		PlanetType type = landforms ? PlanetType.of(body) : null;
		// An ocean world's little land is scattered in archipelagos over deep seas.
		boolean ocean = type == PlanetType.OCEAN;
		this.continentFrequency = 1 / ((ocean ? ARCHIPELAGO_SPACING : CONTINENT_SPACING) * r);
		this.basinDepth = ocean ? DEEP_BASIN_DEPTH : BASIN_DEPTH;
		this.depthLimit = ocean ? DEEP_DEPTH_LIMIT : DEPTH_LIMIT;
		this.ridgeFrequency = 1 / (RIDGE_SPACING * body.scale());
		this.dunes = type == PlanetType.DESERT;
		this.duneCrests = new Noise3(body.seed() ^ 0xD0_E5C2L);
		this.duneFields = new Noise3(body.seed() ^ 0xD0_E5F1L);
		this.star = body.isStar();
		// A star's ground is a sea of lava with outcrops (Phase 7d, StarGround).
		this.seas = star || landforms && type != null && type.hasSeas();
		this.lavaSeas = star || seas && type.hasLavaSeas();
		this.cratered = landforms && type != null && type.cratered();
		this.flat = type == PlanetType.GAS_GIANT;
		this.oceanShare = oceanShare(type);
		this.darkSeas = new Noise3(body.seed() ^ 0x0DA2_C5EAL);

		if (landforms) {
			placeContinents();
		} else {
			this.coast = 0;
			this.spread = 1;
		}

		this.reach = body.buildRadius() - BUILD_MARGIN;
		int amplitude = body.terrainAmplitude();
		// Moons and scorched worlds keep their craters; a scorched world's are stamped over its landforms. An
		// icy moon's young ice keeps few, shallow ones; a volcanic moon's lava buries nearly all.
		PlanetType own = body.kind() == BodySpec.Kind.MOON ? PlanetType.of(body) : type;
		this.icy = own == PlanetType.ICY_MOON ? IcyMoon.of(body) : null;
		CraterField.Surface surface = own == PlanetType.ICY_MOON ? CraterField.Surface.ICY : own == PlanetType.VOLCANIC_MOON ? CraterField.Surface.VOLCANIC : CraterField.Surface.OLD;
		CraterField field = body.kind() == BodySpec.Kind.MOON ? new CraterField(body, this::moonGround, this::sea, surface)
				: cratered ? new CraterField(body, this::landform, this::sea) : null;
		this.craters = field;
		// Volcanoes rise over the craters (on a volcanic moon) or the landforms (on a hothouse, out of its lava seas).
		this.volcanoes = own == PlanetType.VOLCANIC_MOON ? new VolcanoField(body, (x, y, z) -> field.heightAt(x, y, z, moonGround(x, y, z)), true, Double.NEGATIVE_INFINITY)
				: own == PlanetType.HOTHOUSE ? new VolcanoField(body, this::landform, false, SEA_LEVEL_OFFSET + 3) : null;

		if (landforms && craters != null) {
			this.riseLimit = PEAK_LIMIT * amplitude + 2 * craters.highestRim();
		} else if (landforms) {
			this.riseLimit = flat ? GiantClouds.TOP : PEAK_LIMIT * amplitude;
		} else if (craters != null) {
			// Rims and ejecta stack where craters overlap; twice the biggest rim covers it, eased in above that.
			this.riseLimit = amplitude + 2 * craters.highestRim() + (icy != null ? IcyMoon.RIDGE_HEIGHT * Math.sqrt(body.scale()) + IcyMoon.MOUND_HEIGHT * Math.sqrt(body.scale()) : 0)
					+ (volcanoes != null ? volcanoes.tallest() : 0);
		} else {
			this.riseLimit = amplitude;
		}

		this.maxRise = star ? 2 * StarGround.RISE : (int) Math.min(Math.ceil(riseLimit), Math.ceil(reach - r));
		// The floor of the deepest ocean or crater stays well clear of the core.
		double deepest = flat ? 0 : landforms ? depthLimit * amplitude + (craters != null ? 1.5 * craters.deepest() : 0)
				: craters != null ? amplitude + 1.5 * craters.deepest() + (volcanoes != null ? volcanoes.deepestPit() : 0) : amplitude;
		this.maxDepth = star ? StarGround.DEPTH + 2 : (int) Math.min(Math.ceil(deepest), r - body.coreHalfWidth() - 8);
	}

	/** An icy moon's young ice keeps this share of a moon's hills. */
	private static final double ICY_HILLS = 0.45;

	/** A moon's ground before craters: hills, lower and flatter in its dark seas; an icy moon's smooth, with no seas. */
	private double moonGround(double sx, double sy, double sz) {
		double hills = body.terrainAmplitude() * Math.max(-1, Math.min(1, noise.fbm(sx * frequency, sy * frequency, sz * frequency, OCTAVES) + LAND_BIAS));

		if (icy != null) {
			return ICY_HILLS * hills;
		}

		double sea = sea(sx, sy, sz);
		return hills + sea * (DARK_SEA_LEVEL * body.terrainAmplitude() - (1 - DARK_SEA_HILLS) * hills);
	}

	/**
	 * How much a point of a moon's surface is in one of its dark seas, from 0 (highlands) to 1; on a
	 * scorched world, how far out in one of its basins (its smooth plains of old lava, as dark as a
	 * moon's seas); always 0 elsewhere.
	 */
	public double sea(double sx, double sy, double sz) {
		if (landforms) {
			return cratered ? smoothstep(SMOOTH_PLAINS_FROM, SMOOTH_PLAINS_FULL, -inland(sx, sy, sz)) : 0;
		}

		// An icy moon has none: its ice has covered them over.
		if (body.kind() != BodySpec.Kind.MOON || icy != null) {
			return 0;
		}

		double f = 1 / (DARK_SEA_SPACING * r);
		// A wide blend, so their shores slope gently up to the highlands.
		return smoothstep(-0.03, 0.21, darkSeas.fbm(sx * f, sy * f, sz * f, 3));
	}

	/** A moon's craters, or null for other bodies. */
	public @Nullable CraterField craters() {
		return craters;
	}

	/** An icy moon's crust, cracks, geysers and hidden ocean, or null for other bodies. */
	public @Nullable IcyMoon icy() {
		return icy;
	}

	/** A volcanic moon's or a hothouse's volcanoes, or null for other bodies. */
	public @Nullable VolcanoField volcanoes() {
		return volcanoes;
	}

	/** Columns this many blocks out from a crater are looked at for lava: a column's cells lean outward with height, so its lower ones look out from farther along. */
	private static final double LAVA_LEAN = 4;

	/**
	 * The top of the lava over one block column of a face, in a volcano's crater, measured as
	 * {@link #groundOffset} is: the column's cells over its ground up to {@code halfWidth + this - 1} are
	 * lava. {@link #NO_GROUND} where there is none.
	 *
	 * <p>Each cell is lava if it is under the lake's surface in its own direction (as each is ground or
	 * not by the ground's height in its own direction, see {@link #isGround}), so the rim round a lake,
	 * which stands higher than its surface all round, holds it in every cell; and every cell under the
	 * highest such cell down to the ground is lava too, so no lava hangs over air. Eased in as the ground
	 * is.
	 *
	 * @param groundOffset the column's {@link #groundOffset}
	 */
	public int lavaTop(CubeFace face, int lx, int lz, int groundOffset) {
		if (volcanoes == null || groundOffset == NO_GROUND) {
			return NO_GROUND;
		}

		Vector3d s = surfacePoint(face, lx, lz, groundOffset, new Vector3d());
		double lake = volcanoes.lakeNear(s.x, s.y, s.z, LAVA_LEAN);

		if (Double.isNaN(lake)) {
			return NO_GROUND;
		}

		Rot90 toBody = face.localToBody();
		double cx = lx + 0.5, cz = lz + 0.5;
		int highest = r + (int) Math.round(eased(lake, Math.sqrt(s.x * s.x + s.y * s.y + s.z * s.z))) - 1;

		for (int ly = highest; ly > r + groundOffset - 1; ly--) {
			double cy = ly + 0.5, k = r / Math.max(cy, Math.max(Math.abs(cx), Math.abs(cz)));
			double px = toBody.applyX(cx * k, cy * k, cz * k), py = toBody.applyY(cx * k, cy * k, cz * k), pz = toBody.applyZ(cx * k, cy * k, cz * k);
			double surface = volcanoes.lakeAt(px, py, pz);

			if (!Double.isNaN(surface) && cy < r + Math.round(eased(surface, Math.sqrt(px * px + py * py + pz * pz)))) {
				return ly - r + 1;
			}
		}

		return NO_GROUND;
	}

	/** Whether the body holds seas below its nominal surface (planets of types with water or lava seas do; moons' hollows stay dry). */
	public boolean hasSeas() {
		return seas;
	}

	/** Whether its seas are lava (a hothouse's) rather than water. */
	public boolean seasAreLava() {
		return lavaSeas;
	}

	/** The share of the planet's surface that is ocean basin (0 for moons and the star). */
	public double oceanShare() {
		return landforms ? oceanShare : 0;
	}

	public BodySpec body() {
		return body;
	}

	/** The most the ground rises above the nominal surface anywhere, so also the farthest a hill reaches past an edge. */
	public int maxRise() {
		return maxRise;
	}

	/** Whether this is a gas giant, whose ground is the top of its deck of cloud (see {@link GiantClouds}). */
	public boolean isGiant() {
		return flat;
	}

	/** The most the ground falls below the nominal surface anywhere. */
	public int maxDepth() {
		return maxDepth;
	}

	/**
	 * Height of the ground above the nominal surface (negative below it), in whole blocks, in the
	 * direction of the point (sx, sy, sz) on the cube's surface, in body coordinates.
	 */
	public int heightAt(double sx, double sy, double sz) {
		// A star's: an outcrop's top, else its sea's floor (as StarGround makes them: its sea is a planet's, one below the nominal surface).
		if (star) {
			int rise = StarGround.outcropAt(body, sx, sy, sz);
			return rise > 0 ? rise - 1 : -(StarGround.DEPTH + 2);
		}

		if (flat) {
			return (int) Math.round(eased(GiantClouds.TOP, Math.sqrt(sx * sx + sy * sy + sz * sz)));
		}

		if (craters != null) {
			double height = craters.heightAt(sx, sy, sz, landforms ? landform(sx, sy, sz) : moonGround(sx, sy, sz));

			// An icy moon's cracks and geysers, a volcanic moon's volcanoes, over its craters.
			if (icy != null) {
				height += icy.relief(sx, sy, sz);
			}

			if (volcanoes != null) {
				height = volcanoes.heightAt(sx, sy, sz, height);
			}

			return (int) Math.round(eased(Math.max(height, -maxDepth), Math.sqrt(sx * sx + sy * sy + sz * sz)));
		}

		if (!landforms) {
			double hills = noise.fbm(sx * frequency, sy * frequency, sz * frequency, OCTAVES);
			double height = body.terrainAmplitude() * Math.max(-1, Math.min(1, hills + LAND_BIAS));
			return (int) Math.round(eased(height, Math.sqrt(sx * sx + sy * sy + sz * sz)));
		}

		double height = landform(sx, sy, sz);

		// A hothouse's volcanoes.
		if (volcanoes != null) {
			height = volcanoes.heightAt(sx, sy, sz, height);
		}

		return (int) Math.round(eased(Math.max(height, -maxDepth), Math.sqrt(sx * sx + sy * sy + sz * sz)));
	}

	/**
	 * A planet's ground before any craters, in blocks above the nominal surface (not yet eased in under
	 * the limits): continents and basins, hills and mountain ranges.
	 */
	private double landform(double sx, double sy, double sz) {
		double hills = noise.fbm(sx * frequency, sy * frequency, sz * frequency, OCTAVES);
		int amplitude = body.terrainAmplitude();
		double inland = inland(sx, sy, sz);
		double shape, dune = 0;

		if (inland < 0) {
			// The sea floor: a shelf off the coast, then down to the basin, with gentler hills.
			shape = -SHELF_DEPTH * smoothstep(0, SHELF_WIDTH, -inland) - (basinDepth - SHELF_DEPTH) * smoothstep(SHELF_WIDTH, BASIN_WIDTH, -inland) + COAST_HILLS * hills;
		} else {
			double up = smoothstep(0, INLAND, inland), range = ranges(sx, sy, sz, inland);
			shape = LAND_RISE * up + (COAST_HILLS + (1 - COAST_HILLS) * up) * hills + range;
			dune = dunes ? dune(sx, sy, sz, inland, range) : 0;
		}

		// (Cut off at the deepest ocean floor here, as a scorched world's craters are made, before maxDepth is known.)
		return Math.max(amplitude * shape + dune, -depthLimit * amplitude);
	}

	/** How high a desert's dunes stand at a point of the cube's surface, in blocks (0 on any other world). */
	public double duneAt(double sx, double sy, double sz) {
		double inland = inland(sx, sy, sz);
		return dunes && inland >= 0 ? dune(sx, sy, sz, inland, ranges(sx, sy, sz, inland)) : 0;
	}

	/** The spin axis's direction, through the poles (two opposite corners of the cube), the same in body and space axes. */
	private static final double AXIS = 1 / Math.sqrt(3);

	/**
	 * How far toward a pole a point is: the sine of its latitude, 0 on the equator, 1 at a pole (one of
	 * the two corners of the cube the planet spins about, see {@link dev.outercraft.universe.Spin#AXIS}).
	 */
	public static double latitude(double x, double y, double z) {
		return Math.abs(x + y + z) * AXIS / Math.max(Math.sqrt(x * x + y * y + z * z), 1e-9);
	}

	/**
	 * A desert's dunes over the plains, in blocks: long crests running from pole to pole (across the
	 * winds that blow round the planet), in fields with open ground between them, never in the
	 * mountains, near the coast or on the polar caps.
	 *
	 * @param range how high the mountains rise here, in hills' heights
	 */
	private double dune(double sx, double sy, double sz, double inland, double range) {
		double size = Math.sqrt(body.scale()), fields = DUNE_FIELDS * size;
		double where = smoothstep(-0.12, 0.2, duneFields.fbm(sx / fields, sy / fields, sz / fields, 2)) * smoothstep(0.03, 0.15, inland)
				* (1 - smoothstep(0.05, 0.4, range)) * (1 - smoothstep(0.82, 0.9, latitude(sx, sy, sz)));

		if (where <= 0) {
			return 0;
		}

		// A wave round the axis, a whole number of crests round the planet, so they run from pole to pole
		// side by side; a slow noise bends them and shifts them along, so they wander as real dunes do.
		double along = (sx + sy + sz) * AXIS, across = DUNE_SPACING * size, length = DUNE_LENGTH * size;
		double qx = sx - along * AXIS, qy = sy - along * AXIS, qz = sz - along * AXIS;
		double angle = Math.atan2((qx + qy - 2 * qz) / Math.sqrt(6), (qx - qy) / Math.sqrt(2));
		double crests = Math.round(2 * Math.PI * r / across);
		double bend = DUNE_BEND * duneCrests.fbm(sx / length, sy / length, sz / length, 2);
		double wave = 0.5 + 0.5 * Math.sin(angle * crests + bend);
		// Narrow crests between wide troughs.
		return DUNE_HEIGHT * size * where * wave * wave * wave;
	}

	/**
	 * How far inland a point of the cube's surface is, in continent-noise units: negative out at sea,
	 * 0 at the coast.
	 */
	double inland(double sx, double sy, double sz) {
		return (continent(sx, sy, sz) - coast) / spread;
	}

	private double continent(double sx, double sy, double sz) {
		double f = continentFrequency;
		return continents.fbm(sx * f + shiftX, sy * f + shiftY, sz * f + shiftZ, CONTINENT_OCTAVES);
	}

	/**
	 * Finds the coast and the continent noise's spread; on the home planet, first shifts the continents
	 * until the middle of the top face, and the ground around it, is land a little way inland (the
	 * first shift that does, or the best of {@link #SPAWN_TRIES}).
	 */
	private void placeContinents() {
		double bestScore = Double.NEGATIVE_INFINITY, bestX = 0, bestY = 0, bestZ = 0;

		for (int attempt = 0; attempt < (home ? SPAWN_TRIES : 1); attempt++) {
			// A fixed sequence of shifts, far apart in the noise, so the result depends only on the seed.
			long h = body.seed() * 0x9E3779B97F4A7C15L + attempt * 0xBF58476D1CE4E5B9L;
			shiftX = attempt == 0 ? 0 : (h & 0xFFFF) / 64.0;
			shiftY = attempt == 0 ? 0 : ((h >>> 16) & 0xFFFF) / 64.0;
			shiftZ = attempt == 0 ? 0 : ((h >>> 32) & 0xFFFF) / 64.0;
			double[] coastAndSpread = coastAndSpread();
			coast = coastAndSpread[0];
			spread = coastAndSpread[1];

			if (!home) {
				return;
			}

			double score = spawnScore();

			if (score >= 0) {
				return;
			}

			if (score > bestScore) {
				bestScore = score;
				bestX = shiftX;
				bestY = shiftY;
				bestZ = shiftZ;
			}
		}

		shiftX = bestX;
		shiftY = bestY;
		shiftZ = bestZ;
		double[] coastAndSpread = coastAndSpread();
		coast = coastAndSpread[0];
		spread = coastAndSpread[1];
	}

	/**
	 * How well the middle of the top face suits players' first steps: 0 or more when it is inland
	 * between {@link #SPAWN_LOW} and {@link #SPAWN_HIGH} and the ground round it is land; otherwise
	 * how far off that it is (negative).
	 */
	private double spawnScore() {
		double middle = inland(0, r, 0);
		// No more than the foothills of a range on it.
		double score = Math.min(Math.min(middle - SPAWN_LOW, SPAWN_HIGH - middle), SPAWN_FOOTHILLS - ranges(0, r, 0, middle));
		double around = SPAWN_AREA * r;

		for (int i = 0; i < 8; i++) {
			double angle = i * Math.PI / 4, x = around * Math.cos(angle), z = around * Math.sin(angle), inland = inland(x, r, z);
			score = Math.min(score, Math.min(inland - 0.1, SPAWN_FOOTHILLS - ranges(x, r, z, inland)));
		}

		return score;
	}

	/**
	 * The continent noise sampled evenly over the whole cube: the value below which {@link #oceanShare}
	 * of it lies, which is the coast, and how much it spreads.
	 */
	private double[] coastAndSpread() {
		int n = COAST_SAMPLES;
		double[] values = new double[6 * n * n];
		double sum = 0, squares = 0;
		int k = 0;

		for (CubeFace face : CubeFace.ALL) {
			Rot90 toBody = face.localToBody();

			for (int i = 0; i < n; i++) {
				for (int j = 0; j < n; j++) {
					double lx = r * (2 * (i + 0.5) / n - 1), lz = r * (2 * (j + 0.5) / n - 1);
					double v = continent(toBody.applyX(lx, r, lz), toBody.applyY(lx, r, lz), toBody.applyZ(lx, r, lz));
					values[k++] = v;
					sum += v;
					squares += v * v;
				}
			}
		}

		double mean = sum / values.length;
		java.util.Arrays.sort(values);
		return new double[] {values[(int) (oceanShare * values.length)], Math.max(1e-6, Math.sqrt(squares / values.length - mean * mean))};
	}

	/**
	 * Mountain ranges, in hills' heights. They run in long winding belts (where a slow noise is near
	 * zero), only well inland; within a belt the ground is lifted into a massif, and ridged noise
	 * raises ridges, spurs and peaks from it, highest along the belt's middle.
	 */
	private double ranges(double sx, double sy, double sz, double inland) {
		double where = smoothstep(RANGES_FROM, RANGES_FULL, inland);

		if (where <= 0) {
			return 0;
		}

		// Lower away from the middle of the face (see RANGE_STEEPEST): how far out the point is on its face, in blocks.
		double face = Math.max(Math.abs(sx), Math.max(Math.abs(sy), Math.abs(sz)));
		double out = Math.sqrt(Math.max(0, sx * sx + sy * sy + sz * sz - face * face)) * r / face;
		where *= Math.min(1, r / (RANGE_STEEPEST * out));

		double fb = continentFrequency * 0.8;
		double belt = 1 - Math.abs(belts.fbm(sx * fb, sy * fb, sz * fb, 3)) / (BELT_WIDTH * spread);

		if (belt <= 0) {
			return 0;
		}

		where *= smoothstep(0, 0.7, belt);
		return RANGE_HEIGHT * where * (MASSIF + (1 - MASSIF) * where * ridged(sx, sy, sz));
	}

	/**
	 * Ridged noise ("ridged multifractal"): each octave folds the noise about zero so its zero lines
	 * become sharp crests, and the finer octaves count only where the coarser ones are already high, so
	 * ridges branch off ridges and the valleys between stay smooth. Between 0 and about 1.
	 */
	private double ridged(double sx, double sy, double sz) {
		double f = ridgeFrequency, sum = 0, weight = 1, amplitude = 1, total = 0;

		for (int octave = 0; octave < 3; octave++) {
			// Folded with a slightly rounded fold, so crests are sharp but not knife edges that leave lone columns standing.
			double v = ridges.sample(sx * f + octave * 19.1, sy * f + octave * 7.3, sz * f + octave * 13.7);
			double n = 1 - Math.sqrt(v * v + CREST_ROUNDING) * 2.2;
			n = Math.max(0, n);
			n *= n * weight;
			weight = Math.min(1, n * 1.6);
			sum += n * amplitude;
			total += amplitude;
			amplitude *= 0.5;
			f *= 2.1;
		}

		return sum / total;
	}

	private static double smoothstep(double from, double to, double x) {
		double t = Math.max(0, Math.min(1, (x - from) / (to - from)));
		return t * t * (3 - 2 * t);
	}

	/**
	 * How steep the ground is in the direction of the point (sx, sy, sz) on the cube's surface: the
	 * most it rises or falls per block, over a few blocks either way along the face.
	 */
	public double steepness(double sx, double sy, double sz) {
		double ax = Math.abs(sx), ay = Math.abs(sy), az = Math.abs(sz);
		// Step along the two axes the point's face spans.
		int normal = ax >= ay && ax >= az ? 0 : ay >= az ? 1 : 2;
		double most = 0;

		for (int axis = 0; axis < 3; axis++) {
			if (axis == normal) {
				continue;
			}

			double dx = axis == 0 ? STEEP_SPAN : 0, dy = axis == 1 ? STEEP_SPAN : 0, dz = axis == 2 ? STEEP_SPAN : 0;
			int rise = heightAt(sx + dx, sy + dy, sz + dz) - heightAt(sx - dx, sy - dy, sz - dz);
			most = Math.max(most, Math.abs(rise) / (2 * STEEP_SPAN));
		}

		return most;
	}

	/** {@link #steepness} is measured over this many blocks either side. */
	private static final double STEEP_SPAN = 3;

	/**
	 * A height, eased in under the most the ground may rise at a point of the cube's surface this far
	 * from the center: the top of the ground there is {@code distance * (r + height) / r} from the
	 * center, and must stay within {@link #reach}; and the highest ground anywhere is eased in under
	 * {@link #riseLimit} (on planets {@link #PEAK_LIMIT} hills' heights).
	 */
	private double eased(double height, double distance) {
		double most = Math.min(reach * r / distance - r, riseLimit);
		double easeFrom = most * (1 - EASED_SHARE);

		if (height <= easeFrom) {
			return height;
		}

		double room = most - easeFrom;
		return most - room * Math.exp(-(height - easeFrom) / room);
	}

	/**
	 * Whether the block cell with this minimum corner (body coordinates) is ground: the one definition
	 * of the ground, which every face follows for the cells it holds.
	 */
	public boolean isGround(int bx, int by, int bz) {
		// Asked through the owning face's column, exactly as the face's map is made.
		CubeFace face = CubeFace.ownerOfCell(bx, by, bz);
		Vector3i local = face.bodyToLocal().applyCell(bx, by, bz, new Vector3i());
		return groundInColumn(face.localToBody(), local.x + 0.5, local.y, local.z + 0.5);
	}

	/** Whether the block cell with this minimum corner (body coordinates) is sea (water, or a hothouse's lava): not ground, and below the sea's level. */
	public boolean isWater(int bx, int by, int bz) {
		return seas && CubeFace.height(bx + 0.5, by + 0.5, bz + 0.5) < r + SEA_LEVEL_OFFSET && !isGround(bx, by, bz);
	}

	/**
	 * The top of the ground in one block column of a face, in blocks relative to the nominal surface:
	 * the column's cells up to {@code halfWidth + offset - 1} above the center are ground, those above
	 * not. {@link #NO_GROUND} for a column past the face's edge that holds no ground. Only the cells
	 * the face owns count; in a valley or lake that runs over an edge, a column near the edge may hold
	 * none of its own, its top being below the cells it owns.
	 *
	 * @param lx face-local block x of the column (the planet's center is at 0)
	 * @param lz face-local block z of the column
	 */
	public int groundOffset(CubeFace face, int lx, int lz) {
		double cx = lx + 0.5, cz = lz + 0.5;
		double out = Math.max(Math.abs(cx), Math.abs(cz));

		if (out > r + maxRise) {
			return NO_GROUND;
		}

		int top = topCell(face.localToBody(), cx, cz, lowestHeld(lx, lz));

		// Past the edge a column holds only cells at least as high as it is far out.
		if (out > r && top + 0.5 < out) {
			return NO_GROUND;
		}

		return top - r + 1;
	}

	/**
	 * The highest ground cell of a column: the top cell is ground and the one above it is not. Which
	 * direction a cell is in changes a little with its height (columns are not rays from the center),
	 * so this starts from the ground's height straight above the column's foot and follows it, then
	 * steps to the exact boundary. Below {@code lowestHeld} the cells are another face's and the
	 * column is only an estimate there, so ground in the cells the face holds wins.
	 */
	private int topCell(Rot90 toBody, double cx, double cz, int lowestHeld) {
		int top = r - 1 + heightInColumn(toBody, cx, r - 0.5, cz);

		for (int i = 0; i < 4; i++) {
			int next = r - 1 + heightInColumn(toBody, cx, top + 0.5, cz);

			if (next == top) {
				break;
			}

			top = next;
		}

		int lowest = r - maxDepth - 2, highest = r + maxRise + 2;

		while (top > lowest && !groundInColumn(toBody, cx, top, cz)) {
			top--;
		}

		if (top < lowestHeld && groundInColumn(toBody, cx, lowestHeld, cz)) {
			top = lowestHeld;
		}

		while (top < highest && groundInColumn(toBody, cx, top + 1, cz)) {
			top++;
		}

		return top;
	}

	/**
	 * Whether cell {@code ly} of a column is ground, judged as if the column's face held it (which it
	 * does from {@link #lowestHeld} up).
	 */
	private boolean groundInColumn(Rot90 toBody, double cx, int ly, double cz) {
		return ly <= r + heightInColumn(toBody, cx, ly + 0.5, cz) - 1;
	}

	/** The ground's height in the direction of the point {@code y} above the center in a column, seen from the column's face. */
	private int heightInColumn(Rot90 toBody, double cx, double y, double cz) {
		// Along the line from the center through the point, out (or in) to the cube's surface: the
		// face's plane for the cells the face holds, a neighboring face's for those deep below them
		// near an edge (projected onto this face's plane they would land far off the cube).
		double k = r / Math.max(y, Math.max(Math.abs(cx), Math.abs(cz)));
		double x = cx * k, z = cz * k;
		return heightAt(toBody.applyX(x, r, z), toBody.applyY(x, r, z), toBody.applyZ(x, r, z));
	}

	/**
	 * The point on the cube's surface (body coordinates) in the direction of a column's top cell:
	 * where the climate of its surface is read.
	 */
	public Vector3d surfacePoint(CubeFace face, int lx, int lz, int groundOffset, Vector3d out) {
		double cx = lx + 0.5, cz = lz + 0.5, cy = r + (groundOffset == NO_GROUND ? 0 : groundOffset) - 0.5;
		double k = r / Math.max(cy, Math.max(Math.abs(cx), Math.abs(cz)));
		return face.localToBody().apply(out.set(cx * k, cy * k, cz * k), out);
	}

	/**
	 * The lowest cell of a column (face-local block coordinates) that its face can hold; below it the
	 * column's cells are a neighboring face's. (Where a face loses the tie for cells exactly on a
	 * boundary, it holds only from the next cell up.)
	 */
	public static int lowestHeld(int lx, int lz) {
		return Math.max(lx >= 0 ? lx : -lx - 1, lz >= 0 ? lz : -lz - 1);
	}

	/**
	 * What fills the block cell at the given face-local position. The caller must already know the
	 * face owns this cell.
	 *
	 * @param ly face-local block y: height above the planet's center (the nominal surface is at {@code halfWidth})
	 * @param groundOffset result of {@link #groundOffset} for this column
	 */
	public Material materialAt(int lx, int ly, int lz, int groundOffset) {
		int core = body.coreHalfWidth();

		// The core is a hollow cube around the center. This face only ever sees the slice of it that it owns.
		if (ly < core) {
			return Material.CORE;
		}

		if (groundOffset == NO_GROUND) {
			return Material.AIR;
		}

		int top = r + groundOffset - 1; // highest solid cell of this column
		// Highest water cell (none on moons).
		int seaTop = seas ? r + SEA_LEVEL_OFFSET - 1 : Integer.MIN_VALUE;

		if (ly > top) {
			return ly <= seaTop ? Material.WATER : Material.AIR;
		}

		boolean underwater = top < seaTop;

		if (ly == top) {
			return underwater || top == seaTop ? Material.SHORE : Material.TOP;
		}

		if (ly >= top - 3) {
			return underwater ? Material.SHORE : Material.FILLER;
		}

		return Material.ROCK;
	}

	/** Abstract block kinds; the chunk generator maps these to real blocks. */
	public enum Material {
		AIR,
		WATER,
		/** The surface block of dry land (grass). */
		TOP,
		/** The few blocks under the surface (dirt). */
		FILLER,
		/** Lake beds and waterline (sand). */
		SHORE,
		/** Everything deeper (stone). */
		ROCK,
		/** The indestructible center (bedrock). */
		CORE
	}
}
