package dev.outercraft.worldgen;

import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.SystemTraits;

/**
 * How a world looks (Phase 8e): its plants', water's and sky's colors, and its rock and sand, by its star and its
 * traits. Round a dim red star plants are near black, purple or dark red, taking all the light they can; round an orange
 * one bronze; round a hot white or blue one pale blue-green. Toxic air yellows them and hazes the sky; and a world's
 * ground can be of another set of the game's blocks: white (calcite, white sand), red (red sand, terracotta), black
 * (blackstone, basalt, black sand), pale (end stone) or mud.
 *
 * <p>Only worlds made by the rules of Phase 8 look so; Cradle and the worlds made before are as they always were.
 *
 * <p>Pure, safe from any thread: the server's generator, the client's tints and the far ground ask the same.
 *
 * @param plants     the color plants lean toward (RGB), and how far (0 the game's own green, 1 all the way)
 * @param water      likewise the water's
 * @param sky        likewise the sky's and fog's
 * @param palette    which blocks its ground is made of
 * @param clouds     a gas giant's clouds' color as seen from afar, and how far toward it (by its warmth: giants form past the frost
 *                   line, dark brown and orange the nearest in, tan beyond, pale blue ice giants far out)
 */
public record WorldLook(int plants, double plantShare, int water, double waterShare, int sky, double skyShare, Palette palette, int clouds, double cloudShare) {
	/** The sets of the game's blocks a world's ground can be of. */
	public enum Palette {
		NATURAL, WHITE, RED, BLACK, PALE, MUD,
		// Since RULES_VARIED: black ash over all of it, red dust too; dusky violet clays; green-blue prismarine.
		ASH, MAUVE, TEAL
	}

	/** The game's own look: nothing changed. */
	public static final WorldLook NATURAL = new WorldLook(0, 0, 0, 0, 0, 0, Palette.NATURAL, 0, 0);

	/** A gas giant's clouds by its warmth (against Cradle's): the warmths, their colors and how far toward them. */
	private static final double[] GIANT_WARMTH = {0.12, 0.25, 0.4, 0.55, 0.7};
	private static final int[] GIANT_COLOR = {0x9CCCEC, 0xB8D4DC, 0xD8BC8C, 0xC88A50, 0x8A4A2A};
	private static final double[] GIANT_SHARE = {0.55, 0.4, 0.4, 0.5, 0.65};

	/** How bright the game's usual grass is (its luma, 0 to 1): a tinted plant keeps its brightness against this. */
	static final double GRASS_LUMA = 0.62;

	/** Plants' colors by their star's temperature (kelvin): the color, and how far plants lean to it. */
	private static final double[] PLANT_KELVIN = {2400, 3000, 3600, 4300, 5000, 5500, 6100, 7000, 9000, 15000};
	private static final int[] PLANT_COLOR = {0x1E1226, 0x341634, 0x4A1824, 0x7A4A22, 0x8F8A34, 0x91BD59, 0x91BD59, 0x5ABCB0, 0x7AC0DA, 0xA4CCE6};
	private static final double[] PLANT_SHARE = {0.9, 0.88, 0.85, 0.7, 0.4, 0, 0, 0.45, 0.65, 0.75};
	/** The sky's lean by the star's temperature: reddish round cool stars, bluish round hot ones. */
	private static final int[] SKY_COLOR = {0xC07A6A, 0xC88A70, 0xD09A7A, 0xD8B090, 0xE0C8A8, 0xFFFFFF, 0xFFFFFF, 0xB8D0F0, 0xA8C4F4, 0x98B8FF};
	private static final double[] SKY_SHARE = {0.4, 0.36, 0.3, 0.22, 0.12, 0, 0, 0.12, 0.2, 0.28};
	/** Toxic air's color, for plants and the haze. */
	static final int TOXIC = 0xB8C032;

	/** The sky over a crust of tar, where there is air: tan, as such haze is. */
	private static final int TAR_SKY = 0xD8944E;

	/**
	 * How a world looks, by its traits and its star's; the natural look for Cradle, the star, or worlds made before.
	 *
	 * @param rules the generation rules of its world: since {@link dev.outercraft.universe.SystemGenerator#RULES_VARIED} moons are of rock of
	 *              several colors
	 */
	public static WorldLook of(BodySpec body, @Nullable PlanetTraits world, @Nullable SystemTraits star, int rules) {
		// (Worlds made before Phase 8 have no star's traits; home's own two keep theirs exactly.)
		if (world == null || star == null || body.isCradle() || body.isPebble()) {
			return NATURAL;
		}

		double t = star.temperature();
		int plants = lerpTable(PLANT_KELVIN, PLANT_COLOR, t);
		double plantShare = lerpTable(PLANT_KELVIN, PLANT_SHARE, t);
		int sky = lerpTable(PLANT_KELVIN, SKY_COLOR, t);
		double skyShare = lerpTable(PLANT_KELVIN, SKY_SHARE, t);

		// Each world a little its own: its plants' color turned a little round, by its seed.
		double turn = (unit(body.seed(), 1) - 0.5) * 0.16;
		plants = turnHue(plants, turn);

		// Toxic air yellows plants and hazes the sky.
		double toxic = Math.clamp(world.toxicity() / 0.2, 0, 1);
		plants = mix(plants, TOXIC, 0.6 * toxic);
		plantShare = Math.max(plantShare, 0.6 * toxic);
		sky = mix(sky, TOXIC, 0.7 * toxic);
		skyShare = Math.max(skyShare, 0.45 * toxic);

		// Water: greenish under toxic air, darker under a dim red star, teal on hot worlds, pale on cold ones.
		int water = 0x3F76E4;
		double waterShare = 0;

		if (toxic > 0) {
			water = mix(water, 0x7A8E2A, toxic);
			waterShare = 0.6 * toxic;
		} else if (t < 4000) {
			water = 0x2A3A6E;
			waterShare = 0.5;
		} else if (world.warmth() > 1.05) {
			water = 0x2A9A8A;
			waterShare = 0.45 * Math.clamp((world.warmth() - 1.05) / 0.2, 0, 1);
		} else if (world.ice() >= 0.2) {
			water = 0x6FA8D8;
			waterShare = 0.4;
		}

		if (world.giant()) {
			int clouds = lerpTable(GIANT_WARMTH, GIANT_COLOR, world.warmth());
			double cloudShare = lerpTable(GIANT_WARMTH, GIANT_SHARE, world.warmth());
			return new WorldLook(plants, 0, water, 0, mix(sky, clouds, 0.5), Math.max(skyShare, 0.3), Palette.NATURAL, clouds, cloudShare);
		}

		if (varietyOf(world) != null && world.frozen() && varietyOf(world).frost() == TerrainRecipe.Frost.TAR && world.airDensity() >= 0.12) {
			sky = mix(sky, TAR_SKY, 0.75);
			skyShare = Math.max(skyShare, 0.6);
		}

		boolean moon = body.kind() == BodySpec.Kind.MOON;
		Palette palette = !moon ? paletteOf(body, world) : rules >= SystemGenerator.RULES_VARIED && world.features().isEmpty() ? moonPalette(body) : Palette.NATURAL;
		return new WorldLook(plants, plantShare, water, waterShare, sky, skyShare, palette, 0, 0);
	}

	private static TerrainRecipe.@Nullable Variety varietyOf(PlanetTraits world) {
		return world.terrain() == null ? null : world.terrain().variety();
	}

	/** What rock a moon is of, by its seed: gray as Pebble's nearly half the time. */
	private static Palette moonPalette(BodySpec body) {
		return drawn(unit(body.seed(), 4), Palette.BLACK, 0.17, Palette.RED, 0.12, Palette.WHITE, 0.1, Palette.PALE, 0.07, Palette.MAUVE, 0.05, Palette.TEAL, 0.03);
	}

	/** One of these palettes, each as likely as given with it, by a roll; the natural one for the rest. */
	private static Palette drawn(double roll, Object... chances) {
		for (int i = 0; i < chances.length; i += 2) {
			roll -= (Double) chances[i + 1];

			if (roll < 0) {
				return (Palette) chances[i];
			}
		}

		return Palette.NATURAL;
	}

	/** Which blocks the ground of a world with a {@link TerrainRecipe.Variety} is of: any of them on some, those that suit it on more. */
	private static Palette varied(BodySpec body, PlanetTraits world) {
		double roll = unit(body.seed(), 2);

		if (world.volcanism() >= 0.5) {
			return drawn(roll, Palette.ASH, 0.55, Palette.MAUVE, 0.08, Palette.TEAL, 0.07);
		}

		if (world.dryness() >= 0.4) {
			return world.metals() >= 1.1 ? drawn(roll, Palette.RED, 0.25, Palette.TEAL, 0.17, Palette.ASH, 0.13, Palette.MAUVE, 0.08)
					: drawn(roll, Palette.WHITE, 0.2, Palette.MAUVE, 0.17, Palette.PALE, 0.13, Palette.RED, 0.1, Palette.ASH, 0.08);
		}

		if (world.lifeless() && !world.frozen()) {
			return drawn(roll, Palette.BLACK, 0.18, Palette.RED, 0.17, Palette.PALE, 0.15, Palette.MAUVE, 0.1, Palette.WHITE, 0.08);
		}

		if (world.oceanShare() >= 0.55) {
			return drawn(roll, Palette.WHITE, 0.25, Palette.BLACK, 0.17, Palette.MUD, 0.15, Palette.RED, 0.08);
		}

		return drawn(roll, Palette.WHITE, 0.1, Palette.RED, 0.08, Palette.BLACK, 0.08, Palette.PALE, 0.05, Palette.MUD, 0.05);
	}

	/** Which blocks its ground is of: by its traits where they say, else now and then by its seed. Worlds like Cradle keep the game's. */
	static Palette paletteOf(BodySpec body, PlanetTraits world) {
		TerrainRecipe recipe = world.terrain();

		if (recipe == null || recipe.source() == TerrainRecipe.Source.VANILLA || world.giant()) {
			return Palette.NATURAL;
		}

		if (recipe.variety() != null) {
			return varied(body, world);
		}

		double roll = unit(body.seed(), 2);

		if (world.volcanism() >= 0.5) {
			return roll < 0.7 ? Palette.BLACK : Palette.NATURAL;
		}

		if (world.dryness() >= 0.5 && world.metals() >= 1.1) {
			return roll < 0.6 ? Palette.RED : Palette.NATURAL;
		}

		if (recipe.has(TerrainRecipe.Landform.SALT_PLAINS) || world.dryness() >= 0.4 && world.ice() >= 0.2) {
			return roll < 0.5 ? Palette.WHITE : Palette.NATURAL;
		}

		if (world.lifeless() && world.airDensity() < 0.12) {
			return roll < 0.45 ? Palette.PALE : Palette.NATURAL;
		}

		if (world.oceanShare() >= 0.55 && !world.lifeless() && world.warmth() >= 0.9) {
			return roll < 0.45 ? Palette.MUD : Palette.NATURAL;
		}

		// Elsewhere one world in four of its own.
		return roll < 0.25 ? Palette.values()[1 + (int) (unit(body.seed(), 3) * Palette.MUD.ordinal())] : Palette.NATURAL;
	}

	/** Whether anything about it differs from the game's own look. */
	public boolean natural() {
		return plantShare <= 0 && waterShare <= 0 && skyShare <= 0 && cloudShare <= 0 && palette == Palette.NATURAL;
	}

	/** A plant's color (grass, leaves) as on this world: its brightness kept, its color leaned to the world's. */
	public int plant(int rgb) {
		return plantShare <= 0 ? rgb : recolor(rgb, plants, plantShare);
	}

	/** Water's tint as on this world. */
	public int water(int rgb) {
		return water(rgb, 0xFFFFFF);
	}

	/**
	 * Water's color as on this world, where it is not its tint alone but that laid on its texture, or darkened in the deep
	 * ({@code under}): the world's own is laid on the same. (Without it, a toxic world's seas were a third brighter from afar
	 * than near by, with a border where the loaded chunks end, until 2026-12-23.)
	 */
	public int water(int rgb, int under) {
		return waterShare <= 0 ? rgb : mix(rgb, multiplyMix(water, under, 1), waterShare);
	}

	/** A gas giant's clouds' color, near by and from afar: as white cloud lit through its color; any other world's as they are. */
	public int cloud(int rgb) {
		return cloudShare <= 0 ? rgb : multiplyMix(rgb, clouds, cloudShare);
	}

	/** The sky's (or fog's) color as on this world. */
	public int sky(int rgb) {
		return skyShare <= 0 ? rgb : multiplyMix(rgb, sky, skyShare);
	}

	// ---- Blocks ----

	/** The palettes' blocks: made the first time a block is swapped (a universe is made before the game's blocks may be). */
	private static final class Swaps {
		private Swaps() {
		}

		static final Map<Palette, Map<Block, BlockState>> SWAPS = new EnumMap<>(Palette.class);

		static {
			SWAPS.put(Palette.NATURAL, Map.of());
			SWAPS.put(Palette.WHITE, swaps(Blocks.STONE, Blocks.CALCITE, Blocks.ANDESITE, Blocks.DIORITE, Blocks.GRANITE, Blocks.DIORITE, Blocks.SAND,
					Blocks.CONCRETE_POWDER.pick(DyeColor.WHITE), Blocks.SANDSTONE, Blocks.CALCITE, Blocks.GRAVEL, Blocks.CONCRETE_POWDER.pick(DyeColor.LIGHT_GRAY),
					Blocks.COBBLESTONE, Blocks.DIORITE));
			SWAPS.put(Palette.RED, swaps(Blocks.STONE, Blocks.GRANITE, Blocks.ANDESITE, Blocks.TERRACOTTA, Blocks.DIORITE, Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE),
					Blocks.SAND, Blocks.RED_SAND, Blocks.SANDSTONE, Blocks.RED_SANDSTONE, Blocks.GRAVEL, Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN),
					Blocks.COBBLESTONE, Blocks.GRANITE));
			SWAPS.put(Palette.BLACK, swaps(Blocks.STONE, Blocks.BLACKSTONE, Blocks.ANDESITE, Blocks.BASALT, Blocks.DIORITE, Blocks.TUFF, Blocks.GRANITE, Blocks.TUFF,
					Blocks.SAND, Blocks.CONCRETE_POWDER.pick(DyeColor.BLACK), Blocks.SANDSTONE, Blocks.SMOOTH_BASALT, Blocks.GRAVEL, Blocks.TUFF,
					Blocks.COBBLESTONE, Blocks.BLACKSTONE));
			SWAPS.put(Palette.PALE, swaps(Blocks.STONE, Blocks.END_STONE, Blocks.ANDESITE, Blocks.END_STONE, Blocks.DIORITE, Blocks.CALCITE, Blocks.GRANITE, Blocks.END_STONE,
					Blocks.SANDSTONE, Blocks.END_STONE, Blocks.COBBLESTONE, Blocks.END_STONE));
			SWAPS.put(Palette.MUD, swaps(Blocks.SAND, Blocks.MUD, Blocks.SANDSTONE, Blocks.PACKED_MUD, Blocks.GRAVEL, Blocks.CLAY, Blocks.DIRT, Blocks.ROOTED_DIRT));
			// (These three take the deserts' red sand and bands of terracotta too.)
			SWAPS.put(Palette.ASH, swaps(Blocks.STONE, Blocks.BLACKSTONE, Blocks.ANDESITE, Blocks.BASALT, Blocks.DIORITE, Blocks.TUFF, Blocks.GRANITE, Blocks.TUFF,
					Blocks.SAND, Blocks.CONCRETE_POWDER.pick(DyeColor.BLACK), Blocks.RED_SAND, Blocks.CONCRETE_POWDER.pick(DyeColor.GRAY), Blocks.SANDSTONE, Blocks.SMOOTH_BASALT,
					Blocks.RED_SANDSTONE, Blocks.SMOOTH_BASALT, Blocks.GRAVEL, Blocks.TUFF, Blocks.COBBLESTONE, Blocks.BLACKSTONE, Blocks.TERRACOTTA, Blocks.TUFF,
					terracotta(DyeColor.ORANGE), Blocks.BASALT, terracotta(DyeColor.YELLOW), Blocks.TUFF, terracotta(DyeColor.WHITE), Blocks.SMOOTH_BASALT,
					terracotta(DyeColor.RED), Blocks.BLACKSTONE, terracotta(DyeColor.BROWN), Blocks.BLACKSTONE));
			SWAPS.put(Palette.MAUVE, swaps(Blocks.STONE, terracotta(DyeColor.PURPLE), Blocks.ANDESITE, terracotta(DyeColor.MAGENTA), Blocks.DIORITE, terracotta(DyeColor.LIGHT_BLUE),
					Blocks.GRANITE, terracotta(DyeColor.MAGENTA), Blocks.SAND, terracotta(DyeColor.LIGHT_BLUE), Blocks.RED_SAND, terracotta(DyeColor.MAGENTA), Blocks.SANDSTONE,
					terracotta(DyeColor.PURPLE), Blocks.RED_SANDSTONE, terracotta(DyeColor.PURPLE), Blocks.GRAVEL, terracotta(DyeColor.BLUE), Blocks.COBBLESTONE,
					terracotta(DyeColor.PURPLE), Blocks.TERRACOTTA, terracotta(DyeColor.MAGENTA), terracotta(DyeColor.ORANGE), terracotta(DyeColor.LIGHT_BLUE),
					terracotta(DyeColor.YELLOW), Blocks.CALCITE, terracotta(DyeColor.RED), terracotta(DyeColor.PURPLE), terracotta(DyeColor.BROWN), terracotta(DyeColor.BLUE)));
			SWAPS.put(Palette.TEAL, swaps(Blocks.STONE, terracotta(DyeColor.CYAN), Blocks.ANDESITE, Blocks.DARK_PRISMARINE, Blocks.DIORITE, Blocks.PRISMARINE, Blocks.GRANITE,
					Blocks.DARK_PRISMARINE, Blocks.SAND, Blocks.PRISMARINE, Blocks.RED_SAND, Blocks.PRISMARINE, Blocks.SANDSTONE, terracotta(DyeColor.CYAN), Blocks.RED_SANDSTONE,
					Blocks.DARK_PRISMARINE, Blocks.COBBLESTONE, terracotta(DyeColor.CYAN), Blocks.TERRACOTTA, Blocks.DARK_PRISMARINE, terracotta(DyeColor.ORANGE), Blocks.PRISMARINE,
					terracotta(DyeColor.YELLOW), Blocks.PRISMARINE, terracotta(DyeColor.RED), terracotta(DyeColor.CYAN), terracotta(DyeColor.BROWN), Blocks.DARK_PRISMARINE));
		}
	}

	private static Block terracotta(DyeColor color) {
		return Blocks.DYED_TERRACOTTA.pick(color);
	}

	private static Map<Block, BlockState> swaps(Block... pairs) {
		Map<Block, BlockState> map = new IdentityHashMap<>();

		for (int i = 0; i < pairs.length; i += 2) {
			map.put(pairs[i], pairs[i + 1].defaultBlockState());
		}

		return map;
	}

	/** A block of the ground as on this world: of its palette, else as it is. */
	public BlockState swap(BlockState state) {
		if (palette == Palette.NATURAL) {
			return state;
		}

		BlockState swapped = Swaps.SWAPS.get(palette).get(state.getBlock());
		return swapped == null ? state : swapped;
	}

	// ---- Colors ----

	/** A color's luma, 0 to 1. */
	static double luma(int rgb) {
		return (0.299 * (rgb >> 16 & 0xFF) + 0.587 * (rgb >> 8 & 0xFF) + 0.114 * (rgb & 0xFF)) / 255;
	}

	/** A color leaned toward another's hue and darkness, its own brightness against the game's grass kept. */
	static int recolor(int rgb, int target, double share) {
		double k = luma(rgb) / GRASS_LUMA;
		int r = (int) Math.clamp((target >> 16 & 0xFF) * k, 0, 255), g = (int) Math.clamp((target >> 8 & 0xFF) * k, 0, 255), b = (int) Math.clamp((target & 0xFF) * k, 0, 255);
		return mix(rgb, r << 16 | g << 8 | b, share);
	}

	/** Two colors mixed, so much of the second. */
	static int mix(int a, int b, double share) {
		double s = Math.clamp(share, 0, 1);
		int r = (int) Math.round((a >> 16 & 0xFF) + ((b >> 16 & 0xFF) - (a >> 16 & 0xFF)) * s);
		int g = (int) Math.round((a >> 8 & 0xFF) + ((b >> 8 & 0xFF) - (a >> 8 & 0xFF)) * s);
		int c = (int) Math.round((a & 0xFF) + ((b & 0xFF) - (a & 0xFF)) * s);
		return a & 0xFF000000 | r << 16 | g << 8 | c;
	}

	/** A color filtered through another (as light through tinted air), so much of the way. */
	static int multiplyMix(int a, int filter, double share) {
		int r = (a >> 16 & 0xFF) * (filter >> 16 & 0xFF) / 255, g = (a >> 8 & 0xFF) * (filter >> 8 & 0xFF) / 255, b = (a & 0xFF) * (filter & 0xFF) / 255;
		return mix(a, a & 0xFF000000 | r << 16 | g << 8 | b, share);
	}

	/** A color's hue turned round by a share of the circle, its brightness and saturation kept. */
	static int turnHue(int rgb, double turn) {
		double r = (rgb >> 16 & 0xFF) / 255.0, g = (rgb >> 8 & 0xFF) / 255.0, b = (rgb & 0xFF) / 255.0;
		double max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), chroma = max - min;

		if (chroma <= 0) {
			return rgb & 0xFFFFFF;
		}

		double hue = max == r ? (g - b) / chroma : max == g ? 2 + (b - r) / chroma : 4 + (r - g) / chroma;
		hue = ((hue / 6 + turn) % 1 + 1) % 1 * 6;
		double x = chroma * (1 - Math.abs(hue % 2 - 1));
		double[] out = hue < 1 ? new double[] {chroma, x, 0} : hue < 2 ? new double[] {x, chroma, 0} : hue < 3 ? new double[] {0, chroma, x}
				: hue < 4 ? new double[] {0, x, chroma} : hue < 5 ? new double[] {x, 0, chroma} : new double[] {chroma, 0, x};
		double m = max - chroma;
		return (int) Math.round((out[0] + m) * 255) << 16 | (int) Math.round((out[1] + m) * 255) << 8 | (int) Math.round((out[2] + m) * 255);
	}

	private static int lerpTable(double[] keys, int[] colors, double x) {
		if (x <= keys[0]) {
			return colors[0];
		}

		for (int i = 1; i < keys.length; i++) {
			if (x <= keys[i]) {
				return mix(colors[i - 1], colors[i], (x - keys[i - 1]) / (keys[i] - keys[i - 1]));
			}
		}

		return colors[colors.length - 1];
	}

	private static double lerpTable(double[] keys, double[] values, double x) {
		if (x <= keys[0]) {
			return values[0];
		}

		for (int i = 1; i < keys.length; i++) {
			if (x <= keys[i]) {
				return values[i - 1] + (values[i] - values[i - 1]) * (x - keys[i - 1]) / (keys[i] - keys[i - 1]);
			}
		}

		return values[values.length - 1];
	}

	private static double unit(long seed, int which) {
		return GroundDensity.unit(GroundDensity.mix(seed ^ 0x100C_C010L), which);
	}
}
