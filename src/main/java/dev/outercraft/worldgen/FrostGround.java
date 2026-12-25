package dev.outercraft.worldgen;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.Noise3;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.worldgen.TerrainRecipe.Frost;

/**
 * What a frozen world's ground is made of ({@link Frost}, worlds made since 2026-12-23), as pure math: snow, scoured to ice in
 * patches, as all of them were before; glaciers of bare blue ice with snow lying on them in drifts; a red-brown crust, as
 * starlight makes of the ices of far-off worlds, white on its heights and ice where it is broken; or black rock with snow in its
 * hollows. Since {@link SystemGenerator#RULES_LAYERED} bare ground lies in patches, and crags and cliffs show its layers; before,
 * both were a speckle of clumps two blocks wide.
 *
 * <p>Safe from any thread: the chunk generator, the far ground and the model seen from space ask the same.
 */
public final class FrostGround {
	/** Its blocks, for the chunk generator to put real ones to. */
	public enum Block {
		SNOW(0xF4F9FA), PACKED_ICE(0x8EB4FA), BLUE_ICE(0x74A8FD), BROWN(0x4D3324), RED_BROWN(0x985E44), MUD(0x8E6B50), BLACKSTONE(0x2A242A), SMOOTH_BASALT(0x49484E),
		TUFF(0x6C6D67), GRAVEL(0x847F7F), STONE(0x7E7E7E), ANDESITE(0x888889), CALCITE(0xDFE0DC);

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
	/** Patches of bare ground are about half of this across, blocks. */
	private static final double PATCHES = 26.3;
	/** Layers are about half of this thick, blocks, run on sideways for about half of the second, and rise and fall by up to about the third over the fourth. */
	private static final double THICK = 6.1, LONG = 47.3, WAVES = 5, WAVE = 61.7;
	/** Noise values in order, evenly spread over how often they come: see {@link #rank}. */
	private static final float[] SPREAD = spread();

	private static final Map<BodySpec, FrostGround> CACHE = WorldMemory.ofWorld(new ConcurrentHashMap<>());

	private final Frost kind;
	private final boolean layered;
	private final Noise3 drifts, lie;
	private final long seed;
	private final double drift, amplitude;

	private FrostGround(BodySpec body, TerrainRecipe.Variety variety) {
		this.kind = variety.frost();
		this.layered = variety.layered();
		this.seed = body.seed() ^ 0xF205_7L;
		this.drifts = new Noise3(seed);
		this.lie = new Noise3(seed + 1);
		this.drift = 1 / (DRIFTS * body.scale());
		this.amplitude = body.terrainAmplitude();
	}

	/** A world's, or null for one that isn't frozen (and for one whose ground is snow, made before {@link SystemGenerator#RULES_LAYERED}). */
	public static @Nullable FrostGround of(BodySpec body, @Nullable PlanetTraits world) {
		TerrainRecipe.Variety variety = world == null || !world.frozen() || world.terrain() == null ? null : world.terrain().variety();
		return variety == null || variety.frost() == Frost.SNOW && !variety.layered() ? null : CACHE.computeIfAbsent(body, b -> new FrostGround(b, variety));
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

	/** How often two layers of noise are as low as this, 0 to 1: so that a share of them is a share of the ground. */
	private static double rank(double value) {
		int at = Arrays.binarySearch(SPREAD, (float) value);

		if (at >= 0) {
			return at / (double) (SPREAD.length - 1);
		}

		int next = -at - 1;
		return next == 0 ? 0 : next == SPREAD.length ? 1 : (next - 1 + (value - SPREAD[next - 1]) / (SPREAD[next] - SPREAD[next - 1])) / (SPREAD.length - 1);
	}

	private static float[] spread() {
		Noise3 noise = new Noise3(0x5EEDL);
		float[] all = new float[1 << 14], spread = new float[257];

		for (int i = 0; i < all.length; i++) {
			all[i] = (float) noise.fbm(i * 0.7371, i * 0.4142 + 0.31, i * 0.6181 + 0.77, 2);
		}

		Arrays.sort(all);

		for (int i = 0; i < spread.length; i++) {
			spread[i] = all[Math.min(all.length - 1, i * all.length / (spread.length - 1))];
		}

		return spread;
	}

	/** What decides the ground's block at a place, 0 to 1, each value as often: alike over a patch of it. */
	private double patch(double x, double y, double z) {
		return rank(lie.fbm(x / PATCHES, y / PATCHES, z / PATCHES, 2));
	}

	/** The same for bare rock and ice: alike along a layer of it, and another layer a few blocks up. */
	private double layer(double x, double y, double z) {
		double up = Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) + WAVES * drifts.sample(x / WAVE, y / WAVE, z / WAVE), along = up / THICK;
		return rank(lie.fbm(x / LONG + 0.61 * along, y / LONG + 0.53 * along, z / LONG + 0.59 * along, 2));
	}

	/** What decides a block, 0 to 1: by patches or layers, their borders a little ragged; before those, by clumps. */
	private double roll(int bx, int by, int bz, int which, boolean layers) {
		double clump = clump(bx, by, bz, which);
		return !layered ? clump : Math.clamp((layers ? layer(bx + 0.5, by + 0.5, bz + 0.5) : patch(bx + 0.5, by + 0.5, bz + 0.5)) + 0.06 * (clump - 0.5), 0, 0.999999);
	}

	/** The top of open ground, at this cell of the body, the ground there this high over the nominal surface. */
	public Block topAt(int bx, int by, int bz, int ground) {
		double roll = roll(bx, by, bz, 1, false), ragged = 0.05 * clump(bx, by, bz, 1);

		return switch (kind) {
			case GLACIER -> driftAt(bx, by, bz) > 0.06 + ragged ? Block.SNOW : roll < 0.42 ? Block.BLUE_ICE : Block.PACKED_ICE;
			case TAR -> ground > (SNOW_LINE + RAGGED * driftAt(bx, by, bz)) * amplitude ? Block.SNOW : roll < 0.46 ? Block.BROWN : roll < 0.8 ? Block.RED_BROWN
					: roll < 0.95 ? Block.MUD : Block.PACKED_ICE;
			case SOOT -> driftAt(bx, by, bz) > 0.1 + ragged ? Block.SNOW : roll < 0.45 ? Block.BLACKSTONE : roll < 0.76 ? Block.SMOOTH_BASALT
					: roll < 0.92 ? Block.TUFF : Block.GRAVEL;
			case SNOW -> roll < 0.79 ? Block.SNOW : roll < 0.95 ? Block.PACKED_ICE : Block.BLUE_ICE;
		};
	}

	/** Under the top, this many blocks under it. */
	public Block underAt(int bx, int by, int bz, int depth) {
		return switch (kind) {
			case GLACIER -> roll(bx, by, bz, 2, true) < 0.3 ? Block.BLUE_ICE : Block.PACKED_ICE;
			case TAR -> depth > 2 ? Block.PACKED_ICE : roll(bx, by, bz, 2, false) < 0.6 ? Block.BROWN : Block.RED_BROWN;
			case SOOT -> roll(bx, by, bz, 2, true) < 0.6 ? Block.BLACKSTONE : Block.SMOOTH_BASALT;
			case SNOW -> depth <= 1 ? Block.SNOW : Block.PACKED_ICE;
		};
	}

	/** On crags and cliffs, where nothing lies: the ice under a crust of tar shows, or under snow ice and bare rock. */
	public Block cragAt(int bx, int by, int bz) {
		double roll = roll(bx, by, bz, 3, true);

		return switch (kind) {
			case GLACIER -> roll < 0.55 ? Block.BLUE_ICE : Block.PACKED_ICE;
			case TAR -> roll < 0.55 ? Block.PACKED_ICE : roll < 0.8 ? Block.BROWN : Block.RED_BROWN;
			case SOOT -> roll < 0.6 ? Block.BLACKSTONE : roll < 0.9 ? Block.SMOOTH_BASALT : Block.PACKED_ICE;
			case SNOW -> roll < 0.45 ? Block.PACKED_ICE : roll < 0.88 ? Block.STONE : roll < 0.96 ? Block.ANDESITE : Block.CALCITE;
		};
	}

	/**
	 * About what the ground looks like from afar (RGB) at a point of the cube's surface, this high over the nominal surface: its blocks'
	 * colors mixed as they lie, or, where they lie in patches, the patch's there.
	 */
	public int colorAt(double sx, double sy, double sz, int ground) {
		double drift = driftAt(sx, sy, sz);
		double snow = switch (kind) {
			case GLACIER -> (drift - 0.06) / 0.05;
			case TAR -> ground > (SNOW_LINE + RAGGED * drift) * amplitude ? 1 : 0;
			case SOOT -> (drift - 0.1) / 0.05;
			case SNOW -> 1;
		};
		int bare = layered ? soft(patch(sx, sy, sz)) : switch (kind) {
			case GLACIER -> mix(Block.BLUE_ICE, 0.42, Block.PACKED_ICE, 0.58);
			case TAR -> mix(Block.BROWN, 0.46, Block.RED_BROWN, 0.34, Block.MUD, 0.15, Block.PACKED_ICE, 0.05);
			case SOOT -> mix(Block.BLACKSTONE, 0.45, Block.SMOOTH_BASALT, 0.31, Block.TUFF, 0.16, Block.GRAVEL, 0.08);
			case SNOW -> Block.SNOW.color;
		};
		return WorldLook.mix(bare, Block.SNOW.color, snow) & 0xFFFFFF;
	}

	/** The color of the patch of bare ground this value decides ({@link #patch}), one patch's going over into the next's. */
	private int soft(double roll) {
		return switch (kind) {
			case GLACIER -> bands(roll, Block.BLUE_ICE, 0.42, Block.PACKED_ICE);
			case TAR -> bands(roll, Block.BROWN, 0.46, Block.RED_BROWN, 0.8, Block.MUD, 0.95, Block.PACKED_ICE);
			case SOOT -> bands(roll, Block.BLACKSTONE, 0.45, Block.SMOOTH_BASALT, 0.76, Block.TUFF, 0.92, Block.GRAVEL);
			case SNOW -> bands(roll, Block.SNOW, 0.79, Block.PACKED_ICE, 0.95, Block.BLUE_ICE);
		};
	}

	/** The color for a value, 0 to 1, of blocks each up to the value after it, mixed near the borders. */
	private static int bands(double roll, Object... blocks) {
		int color = ((Block) blocks[0]).color;

		for (int i = 1; i < blocks.length; i += 2) {
			color = WorldLook.mix(color, ((Block) blocks[i + 1]).color, 0.5 + (roll - (Double) blocks[i]) / 0.06) & 0xFFFFFF;
		}

		return color;
	}

	/** About the color of its crags from afar (RGB). */
	public int cragColor() {
		return switch (kind) {
			case GLACIER -> mix(Block.BLUE_ICE, 0.55, Block.PACKED_ICE, 0.45);
			case TAR -> mix(Block.PACKED_ICE, 0.55, Block.BROWN, 0.25, Block.RED_BROWN, 0.2);
			case SOOT -> mix(Block.BLACKSTONE, 0.6, Block.SMOOTH_BASALT, 0.3, Block.PACKED_ICE, 0.1);
			case SNOW -> mix(Block.PACKED_ICE, 0.45, Block.STONE, 0.43, Block.ANDESITE, 0.08, Block.CALCITE, 0.04);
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
