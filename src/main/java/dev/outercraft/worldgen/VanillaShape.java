package dev.outercraft.worldgen;

import java.util.Arrays;
import java.util.function.ToDoubleFunction;

import org.jspecify.annotations.Nullable;

import net.minecraft.data.worldgen.TerrainProvider;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.BoundedFloatFunction;
import net.minecraft.util.CubicSpline;
import net.minecraft.util.Interval;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;
import net.minecraft.world.level.biome.OverworldBiomeBuilder;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.synth.Noise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

/**
 * The game's own recipe for its overworld's land (Phase 8b), worked out round a planet: its climate noises
 * (continentalness, erosion, ridges, temperature and vegetation, with vanilla's own octaves and amplitudes), its terrain
 * curves over them ({@link TerrainProvider}'s offset, factor and jaggedness splines, which make its flat plains, rolling
 * hills, plateaus, valleys with their rivers, beaches and jagged peaks) and its overworld biome table
 * ({@link OverworldBiomeBuilder}).
 *
 * <p>Vanilla samples its climate noises flat, over x and z. A planet's are sampled in 3D at the point on its cube's
 * surface, so they run on over the edges with no seam; and from the body's own seed, which clients know, so a client
 * draws a far-off planet as its real ground is. Coordinates here are vanilla's blocks: {@link GroundDensity} fits them
 * to the planet's size.
 *
 * <p>Pure math, safe from any thread.
 */
public final class VanillaShape {
	/** Vanilla's offset baseline, added to its offset spline. */
	static final float OFFSET_BASE = -0.50375f;
	/** Vanilla samples its climate noises at a quarter of the block coordinates, shifted by four times its offset noise. */
	static final double CLIMATE_SCALE = 0.25, SHIFT = 4;
	/** Vanilla samples its jagged noise this much finer than block coordinates. */
	static final double JAGGED_SCALE = 1500;

	/** The climate at a point, as vanilla's splines read it. */
	record Climb(float continents, float erosion, float ridges, float ridgesFolded) {
	}

	/** One coordinate of the climate, as a spline reads it. */
	private record Coordinate(String name, ToDoubleFunction<Climb> value) implements BoundedFloatFunction<Climb> {
		@Override
		public float apply(Climb climb) {
			return (float) value.applyAsDouble(climb);
		}

		@Override
		public Interval range() {
			return Interval.of(-2, 2);
		}
	}

	private static final Coordinate CONTINENTS = new Coordinate("continents", Climb::continents), EROSION = new Coordinate("erosion", Climb::erosion),
			RIDGES = new Coordinate("ridges", Climb::ridges), FOLDED = new Coordinate("ridges_folded", Climb::ridgesFolded);
	private static final CubicSpline<Coordinate> OFFSET = TerrainProvider.overworldOffset(CONTINENTS, EROSION, FOLDED, false);
	private static final CubicSpline<Coordinate> FACTOR = TerrainProvider.overworldFactor(CONTINENTS, EROSION, RIDGES, FOLDED, false);
	private static final CubicSpline<Coordinate> JAGGEDNESS = TerrainProvider.overworldJaggedness(CONTINENTS, EROSION, RIDGES, FOLDED, false);

	private static volatile @Nullable SurfaceBiomes<ResourceKey<Biome>> biomes;

	/**
	 * Everything vanilla's land reads at one point of a planet's surface: its climate, and the terrain curves' values
	 * there.
	 *
	 * @param offset     how high the land stands, in vanilla's depth units (128 blocks each), with vanilla's baseline
	 * @param factor     how sharply solid gives way to air with height: big on flat land, small where it is rugged
	 * @param jaggedness how much its peaks are broken up
	 */
	public record Sample(float continents, float erosion, float ridges, float temperature, float vegetation, float offset, float factor, float jaggedness) {
		/** Vanilla's "peaks and valleys": -1 in valleys (where its rivers run), 1 on peaks. */
		public float ridgesFolded() {
			return TerrainProvider.peaksAndValleys(ridges);
		}
	}

	private final Noise continentalness, erosion, ridge, temperature, vegetation, shift, jagged;
	/** How much more finely than vanilla's its continents and erosion are sampled, and its temperature and vegetation. */
	private final double broad, climate;
	/** How much more land than vanilla's (added to its continentalness). */
	private final double continents;
	/** How much more rugged, warmer and wetter than vanilla's (taken from its erosion, added to its temperature and vegetation). */
	private final float rugged, warmer, wetter;

	/**
	 * @param seed  the body's own seed
	 * @param broad   how much more finely than vanilla's its continents and erosion are sampled (1 for vanilla's): a planet
	 *                is much smaller than vanilla's endless world, and should still have a few continents on it
	 * @param climate how much more finely than vanilla's its temperature and vegetation are sampled
	 */
	public VanillaShape(long seed, double broad, double climate) {
		this(seed, broad, climate, 0);
	}

	/** @param continents how much more land than vanilla's (positive) or less (negative): added to its continentalness */
	public VanillaShape(long seed, double broad, double climate, double continents) {
		this(seed, broad, climate, continents, null);
	}

	/** @param variety how much more rugged, warm and wet its land is than vanilla's; null for vanilla's own */
	public VanillaShape(long seed, double broad, double climate, double continents, TerrainRecipe.@Nullable Variety variety) {
		this.rugged = variety == null ? 0 : (float) variety.rugged();
		this.warmer = variety == null ? 0 : (float) variety.warmer();
		this.wetter = variety == null ? 0 : (float) variety.wetter();
		this.broad = broad;
		this.climate = climate;
		this.continents = continents;
		this.continentalness = noise(seed, 1, -9, 0.8880832896205223, 1, 1, 2, 2, 2, 1, 1, 1, 1);
		this.erosion = noise(seed, 2, -9, 1.063180125160734, 1, 1, 0, 1, 1);
		this.ridge = noise(seed, 3, -7, 0.9147152149950137, 1, 2, 1, 0, 0, 0);
		this.temperature = noise(seed, 4, -10, 1.2453007926713473, 1.5, 0, 1, 0, 0, 0);
		this.vegetation = noise(seed, 5, -8, 0.9494731054427978, 1, 1, 0, 0, 0, 0);
		this.shift = noise(seed, 6, -3, 0.9381732587751005, 1, 1, 1, 0);
		double[] ones = new double[16];
		Arrays.fill(ones, 1);
		this.jagged = noise(seed, 7, -16, 1.0383104856073737, ones);
	}

	/** One of vanilla's noises (its octaves and amplitudes as in its data), seeded from the body's seed. */
	static Noise noise(long seed, int which, int baseOctave, double baseAmplitude, double... modifiers) {
		NormalNoise.Builder builder = NormalNoise.builder().setBaseOctave(baseOctave).setOctaveCount(modifiers.length).setBaseAmplitude(baseAmplitude);

		for (int i = 0; i < modifiers.length; i++) {
			builder.setAmplitudeModifier(i, modifiers[i]);
		}

		return builder.build().create(random(seed, which));
	}

	/** A random source of a body's own, one per noise. */
	static RandomSource random(long seed, int which) {
		return new XoroshiroRandomSource(seed ^ 0x9E37_79B9_7F4A_7C15L * which, (seed * 31 + which) ^ 0x5DEE_CE66_DL);
	}

	/**
	 * Everything vanilla's land reads at a point of the planet's surface, in vanilla blocks (the planet's surface point,
	 * fitted to vanilla's size).
	 */
	public Sample sample(double x, double y, double z) {
		// Vanilla's climate is shifted by its offset noise, sampled at a quarter: here in three directions, as a 3D point needs.
		double qx = x * CLIMATE_SCALE, qy = y * CLIMATE_SCALE, qz = z * CLIMATE_SCALE;
		double sx = qx + SHIFT * shift.get(x * 0.25, y * 0.25, z * 0.25), sy = qy + SHIFT * shift.get(y * 0.25, z * 0.25, x * 0.25),
				sz = qz + SHIFT * shift.get(z * 0.25, x * 0.25, y * 0.25);
		float c = (float) (continentalness.get(sx * broad, sy * broad, sz * broad) + continents), e = erosion.get(sx * broad, sy * broad, sz * broad) - rugged;
		float w = ridge.get(sx, sy, sz);
		float t = temperature.get(sx * climate, sy * climate, sz * climate) + warmer, v = vegetation.get(sx * climate, sy * climate, sz * climate) + wetter;
		Climb climb = new Climb(c, e, w, TerrainProvider.peaksAndValleys(w));
		return new Sample(c, e, w, t, v, OFFSET_BASE + CubicSpline.sample(OFFSET, climb), CubicSpline.sample(FACTOR, climb), CubicSpline.sample(JAGGEDNESS, climb));
	}

	/** Vanilla's jagged noise at a point of the surface (vanilla blocks), broken up by half below 0 as vanilla does. */
	public double jagged(double x, double y, double z) {
		double n = jagged.get(x * JAGGED_SCALE, y * JAGGED_SCALE, z * JAGGED_SCALE);
		return n > 0 ? n : n / 2;
	}

	/** The biome vanilla's table puts at a point of this climate on the surface (depth 0). */
	public static ResourceKey<Biome> biome(Sample sample) {
		return biome(sample.temperature(), sample.vegetation(), sample.continents(), sample.erosion(), sample.ridges());
	}

	/** The biome vanilla's table puts at a point of the surface (depth 0) of this temperature, vegetation, continentalness, erosion and weirdness (its ridges). */
	public static ResourceKey<Biome> biome(float temperature, float vegetation, float continents, float erosion, float ridges) {
		return table().at(temperature, vegetation, continents, erosion, ridges);
	}

	private static SurfaceBiomes<ResourceKey<Biome>> table() {
		SurfaceBiomes<ResourceKey<Biome>> table = biomes;

		if (table == null) {
			table = new SurfaceBiomes<>(MultiNoiseBiomeSourceParameterList.knownPresets().get(MultiNoiseBiomeSourceParameterList.Preset.OVERWORLD));
			biomes = table;
		}

		return table;
	}
}
