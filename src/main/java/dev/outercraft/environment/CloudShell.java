package dev.outercraft.environment;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Spin;
import dev.outercraft.worldgen.GiantClouds;

/**
 * A planet's clouds, as pure math: a shell the same shape as the planet, a cube a set height above
 * its nominal surface, laid with cells like the game's own clouds (12 blocks across, 4 thick). Each
 * face of the shell is a grid of cells; at its edges the shell turns the corner with the planet, so
 * the layer bends over the edges instead of running off flat into space. It turns with the planet;
 * the pattern of cloud and clear sky drifts slowly over the ground (turning about the planet's axis a
 * little faster than the ground does), and thickens in rain.
 *
 * <p>Only planets with air have clouds, and how cloudy depends on what they are like: ocean worlds more than
 * Cradle, deserts few, frozen worlds fewer, hothouses overcast all over. As a world is terraformed its
 * clouds turn toward Cradle's; an airless one's first thin air has few.
 */
public final class CloudShell {
	/** A cell's width and thickness, in blocks, as the game's clouds. */
	public static final double CELL = 12, THICK = 4;
	/**
	 * How high the layer's bottom lies above the nominal surface over a face's middle: this many hills'
	 * heights, or the tallest hills and {@link #OVER_HILLS} more if that is lower (big worlds' hills are
	 * tall), but at least {@link #LOWEST}.
	 */
	static final double HEIGHT_IN_HILLS = 2.6, OVER_HILLS = 48, LOWEST = 40;
	/**
	 * How fast the pattern drifts over the ground, in blocks a tick: a cell a minute, a third as fast as
	 * the game's clouds (which slide; these fade from cell to cell, which looks restless any faster).
	 */
	static final double DRIFT = 0.01;
	/** How big clumps of cloud are: the spacing of the noise they come from, in blocks. */
	static final double CLUMPS = 64;
	/** Cells are cloudy where the noise is above this (lower in rain, so more of them), fading in over the third. */
	static final double CLEAR = 0.0, RAIN_CLEAR = -0.13, FADE = 0.07;
	/** How much clearer an ocean world, a desert, a frozen world and a hothouse each are than Cradle, and a gas giant: a shift of {@link #CLEAR}. */
	static final double OCEAN_CLEARER = -0.06, DESERT_CLEARER = 0.24, FROZEN_CLEARER = 0.1, HOTHOUSE_CLEARER = -0.8, GIANT_CLEARER = -0.25;

	/**
	 * How much clearer (above 0) or cloudier a world is than Cradle, as a shift of {@link #CLEAR}: the more of an ocean
	 * world, the cloudier, the drier or more frozen the clearer, and the more poisonous its air the more overcast.
	 */
	static double clearer(@Nullable PlanetTraits world) {
		if (world == null) {
			return 0;
		}

		if (world.giant()) {
			return GIANT_CLEARER;
		}

		return OCEAN_CLEARER * world.oceanic() + DESERT_CLEARER * world.dryness() + FROZEN_CLEARER * world.ice() + HOTHOUSE_CLEARER * world.toxicity();
	}

	/** {@link #clearer(PlanetTraits)} of a kind of world. */
	static double clearer(@Nullable PlanetType type) {
		return type == null ? 0 : clearer(type.traits());
	}

	/** How much clearer than Cradle a world is when it first has air from terraforming. */
	static final double FIRST_AIR = 0.3;

	/**
	 * How much clearer or cloudier a world is than Cradle, this far terraformed (see
	 * {@link Terraforming#progress}): turning toward Cradle's clouds as its air does.
	 */
	static double clearer(@Nullable PlanetTraits world, double progress) {
		double own = clearer(world);

		if (world == null || !Terraforming.terraformable(world) || progress <= 0) {
			return own;
		}

		if (!world.air().any()) {
			return FIRST_AIR * (1 - Math.clamp((progress - Terraforming.THIN_AT) / (1 - Terraforming.THIN_AT), 0, 1));
		}

		return own * (1 - Math.min(1, progress));
	}

	/** {@link #clearer(PlanetTraits, double)} of a kind of world. */
	static double clearer(@Nullable PlanetType type, double progress) {
		return clearer(type == null ? null : type.traits(), progress);
	}

	private static final Map<BodySpec, CloudShell> CACHE = new ConcurrentHashMap<>();

	private final BodySpec body;
	private final Noise3 noise;
	/** Half the width of the cube the layer's bottom lies on, and the size and number of cells along each side of a face. */
	private final double half, size;
	private final int cells;
	/** What the planet is like, which with how far it has been terraformed shifts {@link #CLEAR} and {@link #RAIN_CLEAR}. */
	private final @Nullable PlanetTraits world;

	/** A planet's clouds, or null for a body with no air. */
	public static @Nullable CloudShell of(BodySpec body) {
		return LocalAir.hasAir(body) ? CACHE.computeIfAbsent(body, CloudShell::new) : null;
	}

	CloudShell(BodySpec body) {
		this.body = body;
		this.noise = new Noise3(body.seed() ^ 0xC10D_5EEDL);
		this.world = PlanetTraits.of(body);
		int r = body.halfWidth();
		// A gas giant's drawn clouds lie just over the billows of its deck of real cloud.
		double amplitude = body.terrainAmplitude();
		double height = world != null && world.giant() ? GiantClouds.DRAWN_CLOUDS
				: Math.max(LOWEST, Math.min(HEIGHT_IN_HILLS * amplitude, amplitude + OVER_HILLS));
		this.half = r + height;
		this.cells = Math.max(1, (int) Math.round(2 * half / CELL));
		this.size = 2 * half / cells;
	}

	public BodySpec body() {
		return body;
	}

	/** How far the layer's bottom lies from the center, measured the cube's way (its half-width). */
	public double bottom() {
		return half;
	}

	/** How high the layer's bottom lies above the nominal surface over a face's middle. */
	public double height() {
		return half - body.halfWidth();
	}

	/**
	 * How far from the center the layer's bottom lies, measured the cube's way, toward a point (any
	 * point in that direction, in the body's axes): {@link #bottom} over most of each face, but lower
	 * toward the cube's corners where the ceiling (a sphere) comes nearer, so that the layer's top
	 * stays well inside it there. (Above the ceiling only its tops would be drawn, seen from outside, so
	 * clouds poking past it would vanish as you flew up into them.) The same for every face that shares
	 * a point, so the faces' layers still meet at their edges.
	 */
	public double bottomToward(double x, double y, double z) {
		double cube = Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z)));

		if (cube <= 0) {
			return half;
		}

		// How much farther than its cube's half-width a point is from the center in this direction (1 to the root of 3).
		double stretch = Math.sqrt(x * x + y * y + z * z) / cube;
		return Math.min(half, (body.ceilingRadius() - CEILING_GAP) / (stretch * (1 + THICK / half)));
	}

	/** The lowest the layer's bottom comes, at the cube's corners (see {@link #bottomToward}). */
	public double lowest() {
		return bottomToward(1, 1, 1);
	}

	/** The layer's top stays this far inside the ceiling. */
	private static final double CEILING_GAP = 8;

	/** Cells along each side of each face of the shell. */
	public int cells() {
		return cells;
	}

	/** A cell's width (a little over or under {@link #CELL}, so that whole cells fill each face). */
	public double cellSize() {
		return size;
	}

	/**
	 * How much cloud a cell holds, from 0 (clear sky) to 1, at universe time {@code t} with this much
	 * rain (0 to 1). Cells at the edge of a clump are thin, and as the pattern drifts they fade in and
	 * out rather than popping.
	 *
	 * @param i the cell's place along the face's local x, from 0 at -half
	 * @param j along its local z
	 */
	public float cover(CubeFace face, int i, int j, double t, float rain) {
		double lx = -half + (i + 0.5) * size, lz = -half + (j + 0.5) * size;
		// The point of the planet's surface under the cell, turned back by how far the clouds have drifted.
		Vector3d p = face.localToBody().apply(new Vector3d(lx, half, lz), new Vector3d()).mul(body.halfWidth() / half);
		Spin.turn(p, -t * DRIFT / half, p);
		double n = noise.fbm(p.x / CLUMPS, p.y / CLUMPS, p.z / CLUMPS, 3);
		double clear = clearer(world, Terraforming.progress(body)) + CLEAR + (RAIN_CLEAR - CLEAR) * Math.clamp(rain, 0, 1);
		double x = Math.clamp((n - clear) / FADE, 0, 1);
		return (float) (x * x * (3 - 2 * x));
	}

	/** The share of the shell's cells holding any cloud at all at time {@code t}, sampled every {@code step} cells. */
	public double coverage(double t, float rain, int step) {
		int cloudy = 0, all = 0;

		for (CubeFace face : CubeFace.ALL) {
			for (int i = 0; i < cells; i += step) {
				for (int j = 0; j < cells; j += step) {
					cloudy += cover(face, i, j, t, rain) > 0 ? 1 : 0;
					all++;
				}
			}
		}

		return cloudy / (double) all;
	}
}
