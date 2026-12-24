package dev.outercraft.worldgen;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.worldgen.TerrainRecipe.Frost;

/**
 * What a frozen world's ground is made of where it is not snow like all of them were ({@link Frost}, worlds made since 2026-12-23),
 * as pure math: glaciers of bare blue ice with snow lying on them in drifts; a red-brown crust, as starlight makes of the ices of
 * far-off worlds, white on its heights and ice where it is broken; or black rock with snow in its hollows.
 *
 * <p>Safe from any thread: the chunk generator, the far ground and the model seen from space ask the same.
 */
public final class FrostGround {
	/** Its blocks, for the chunk generator to put real ones to. */
	public enum Block {
		SNOW(0xF4F9FA), PACKED_ICE(0x8EB4FA), BLUE_ICE(0x74A8FD), BROWN(0x4D3324), RED_BROWN(0x985E44), MUD(0x8E6B50), BLACKSTONE(0x2A242A), SMOOTH_BASALT(0x49484E),
		TUFF(0x6C6D67), GRAVEL(0x847F7F);

		/** About its color from afar (RGB). */
		final int color;

		Block(int color) {
			this.color = color;
		}
	}

	/** Drifts of snow are about this far apart at 1x, blocks. */
	private static final double DRIFTS = 34;
	/** On a crust of tar, snow lies above this many hills' heights, its edge ragged by the second. */
	private static final double SNOW_LINE = 1.05, RAGGED = 0.5;

	private static final Map<BodySpec, FrostGround> CACHE = new ConcurrentHashMap<>();

	private final Frost kind;
	private final Noise3 drifts;
	private final long seed;
	private final double drift, amplitude;

	private FrostGround(BodySpec body, Frost kind) {
		this.kind = kind;
		this.seed = body.seed() ^ 0xF205_7L;
		this.drifts = new Noise3(seed);
		this.drift = 1 / (DRIFTS * body.scale());
		this.amplitude = body.terrainAmplitude();
	}

	/** A world's, or null for one whose ground is snow, or that isn't frozen. */
	public static @Nullable FrostGround of(BodySpec body, @Nullable PlanetTraits world) {
		TerrainRecipe.Variety variety = world == null || !world.frozen() || world.terrain() == null ? null : world.terrain().variety();
		return variety == null || variety.frost() == Frost.SNOW ? null : CACHE.computeIfAbsent(body, b -> new FrostGround(b, variety.frost()));
	}

	public Frost kind() {
		return kind;
	}

	/** How deep in a drift of snow a place is: about -0.5 to 0.5. */
	private double driftAt(double x, double y, double z) {
		return drifts.fbm(x * drift, y * drift, z * drift, 3);
	}

	private double clump(int bx, int by, int bz, int which) {
		return PlanetUnderground.unit(PlanetUnderground.hash(seed + which, bx >> 1, by >> 1, bz >> 1));
	}

	/** The top of open ground, at this cell of the body, the ground there this high over the nominal surface. */
	public Block topAt(int bx, int by, int bz, int ground) {
		double roll = clump(bx, by, bz, 1);

		return switch (kind) {
			case GLACIER -> driftAt(bx, by, bz) > 0.06 + 0.05 * roll ? Block.SNOW : roll < 0.42 ? Block.BLUE_ICE : Block.PACKED_ICE;
			case TAR -> ground > (SNOW_LINE + RAGGED * driftAt(bx, by, bz)) * amplitude ? Block.SNOW : roll < 0.46 ? Block.BROWN : roll < 0.8 ? Block.RED_BROWN
					: roll < 0.95 ? Block.MUD : Block.PACKED_ICE;
			case SOOT -> driftAt(bx, by, bz) > 0.1 + 0.05 * roll ? Block.SNOW : roll < 0.45 ? Block.BLACKSTONE : roll < 0.76 ? Block.SMOOTH_BASALT
					: roll < 0.92 ? Block.TUFF : Block.GRAVEL;
			case SNOW -> Block.SNOW;
		};
	}

	/** Under the top, this many blocks under it. */
	public Block underAt(int bx, int by, int bz, int depth) {
		return switch (kind) {
			case GLACIER -> clump(bx, by, bz, 2) < 0.3 ? Block.BLUE_ICE : Block.PACKED_ICE;
			case TAR -> depth > 2 ? Block.PACKED_ICE : clump(bx, by, bz, 2) < 0.6 ? Block.BROWN : Block.RED_BROWN;
			case SOOT -> clump(bx, by, bz, 2) < 0.6 ? Block.BLACKSTONE : Block.SMOOTH_BASALT;
			case SNOW -> Block.PACKED_ICE;
		};
	}

	/** On crags and cliffs, where nothing lies: the ice under a crust of tar shows. */
	public Block cragAt(int bx, int by, int bz) {
		double roll = clump(bx, by, bz, 3);

		return switch (kind) {
			case GLACIER -> roll < 0.55 ? Block.BLUE_ICE : Block.PACKED_ICE;
			case TAR -> roll < 0.55 ? Block.PACKED_ICE : roll < 0.8 ? Block.BROWN : Block.RED_BROWN;
			case SOOT -> roll < 0.6 ? Block.BLACKSTONE : roll < 0.9 ? Block.SMOOTH_BASALT : Block.PACKED_ICE;
			case SNOW -> Block.PACKED_ICE;
		};
	}

	/** About what the ground looks like from afar (RGB) at a point of the cube's surface, this high over the nominal surface: its blocks' colors mixed as they lie. */
	public int colorAt(double sx, double sy, double sz, int ground) {
		double drift = driftAt(sx, sy, sz);
		double snow = switch (kind) {
			case GLACIER -> (drift - 0.06) / 0.05;
			case TAR -> ground > (SNOW_LINE + RAGGED * drift) * amplitude ? 1 : 0;
			case SOOT -> (drift - 0.1) / 0.05;
			case SNOW -> 1;
		};
		int bare = switch (kind) {
			case GLACIER -> mix(Block.BLUE_ICE, 0.42, Block.PACKED_ICE, 0.58);
			case TAR -> mix(Block.BROWN, 0.46, Block.RED_BROWN, 0.34, Block.MUD, 0.15, Block.PACKED_ICE, 0.05);
			case SOOT -> mix(Block.BLACKSTONE, 0.45, Block.SMOOTH_BASALT, 0.31, Block.TUFF, 0.16, Block.GRAVEL, 0.08);
			case SNOW -> Block.SNOW.color;
		};
		return WorldLook.mix(bare, Block.SNOW.color, snow) & 0xFFFFFF;
	}

	/** About the color of its crags from afar (RGB). */
	public int cragColor() {
		return switch (kind) {
			case GLACIER -> mix(Block.BLUE_ICE, 0.55, Block.PACKED_ICE, 0.45);
			case TAR -> mix(Block.PACKED_ICE, 0.55, Block.BROWN, 0.25, Block.RED_BROWN, 0.2);
			case SOOT -> mix(Block.BLACKSTONE, 0.6, Block.SMOOTH_BASALT, 0.3, Block.PACKED_ICE, 0.1);
			case SNOW -> Block.PACKED_ICE.color;
		};
	}

	/** Blocks' colors mixed by their shares (pairs of block and share). */
	private static int mix(Object... shares) {
		double r = 0, g = 0, b = 0;

		for (int i = 0; i < shares.length; i += 2) {
			int color = ((Block) shares[i]).color;
			double share = (Double) shares[i + 1];
			r += share * (color >> 16 & 0xFF);
			g += share * (color >> 8 & 0xFF);
			b += share * (color & 0xFF);
		}

		return (int) Math.round(r) << 16 | (int) Math.round(g) << 8 | (int) Math.round(b);
	}
}
