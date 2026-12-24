package dev.outercraft.lod;

import java.util.EnumSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetTerrain;
import dev.outercraft.worldgen.WorldLook;

/**
 * What a world's land looks like from afar, for its simplified model ({@link BodyLod}): a biome's usual color, or on a world that looks
 * otherwise ({@link WorldLook}) what the blocks its chunks are made of come to, and its plants' own color. (Until 2026-12-23 every
 * world was drawn in the usual colors: a world of black rock was orange from space, and black on its ground.)
 */
final class GroundColors {
	/** Biomes whose grass lies under snow. */
	private static final Set<PlanetBiome> SNOWY = EnumSet.of(PlanetBiome.SNOWY_PLAINS, PlanetBiome.SNOWY_TAIGA, PlanetBiome.GROVE);
	/** Bare rock on crags. */
	private static final int CRAG = 0x85827E;

	private GroundColors() {
	}

	/** Blocks' average colors from above (made when first asked for: a world of the usual look needs none, nor the game's blocks). */
	private static final class Tones {
		static final Map<Block, Integer> OF = new IdentityHashMap<>();

		static {
			OF.put(Blocks.STONE, 0x7E7E7E);
			OF.put(Blocks.CALCITE, 0xDFE0DD);
			OF.put(Blocks.ANDESITE, 0x888889);
			OF.put(Blocks.DIORITE, 0xBDBCBD);
			OF.put(Blocks.GRANITE, 0x956756);
			OF.put(Blocks.SAND, 0xDBCFA3);
			OF.put(Blocks.RED_SAND, 0xBF6721);
			OF.put(Blocks.GRAVEL, 0x847F7F);
			OF.put(Blocks.TERRACOTTA, 0x985E44);
			OF.put(Blocks.BLACKSTONE, 0x2A242A);
			OF.put(Blocks.BASALT, 0x515156);
			OF.put(Blocks.SMOOTH_BASALT, 0x49484E);
			OF.put(Blocks.TUFF, 0x6C6D67);
			OF.put(Blocks.END_STONE, 0xDCDF9E);
			OF.put(Blocks.MUD, 0x3C393D);
			OF.put(Blocks.PACKED_MUD, 0x8E6B50);
			OF.put(Blocks.CLAY, 0xA1A6B3);
			OF.put(Blocks.PRISMARINE, 0x63A292);
			OF.put(Blocks.DARK_PRISMARINE, 0x345C4C);
			OF.put(Blocks.CONCRETE_POWDER.pick(DyeColor.WHITE), 0xE2E3E4);
			OF.put(Blocks.CONCRETE_POWDER.pick(DyeColor.LIGHT_GRAY), 0x9B9B94);
			OF.put(Blocks.CONCRETE_POWDER.pick(DyeColor.GRAY), 0x4D5155);
			OF.put(Blocks.CONCRETE_POWDER.pick(DyeColor.BLACK), 0x191B20);
			OF.put(Blocks.DYED_TERRACOTTA.pick(DyeColor.ORANGE), 0xA25426);
			OF.put(Blocks.DYED_TERRACOTTA.pick(DyeColor.MAGENTA), 0x96586D);
			OF.put(Blocks.DYED_TERRACOTTA.pick(DyeColor.LIGHT_BLUE), 0x716D8A);
			OF.put(Blocks.DYED_TERRACOTTA.pick(DyeColor.PURPLE), 0x764656);
			OF.put(Blocks.DYED_TERRACOTTA.pick(DyeColor.BLUE), 0x4A3C5B);
			OF.put(Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN), 0x4D3324);
			OF.put(Blocks.DYED_TERRACOTTA.pick(DyeColor.CYAN), 0x575B5B);
			OF.put(Blocks.DYED_TERRACOTTA.pick(DyeColor.BLACK), 0x251710);
		}
	}

	/** The color of a world's ground of this block, as the world has it. */
	private static int tone(WorldLook look, Block block) {
		return Tones.OF.getOrDefault(look.swap(block.defaultBlockState()).getBlock(), 0x7E7E7E);
	}

	/** Blocks' colors mixed by their shares. */
	private static int mixed(WorldLook look, Object... shares) {
		double r = 0, g = 0, b = 0;

		for (int i = 0; i < shares.length; i += 2) {
			int color = tone(look, (Block) shares[i]);
			double share = (Double) shares[i + 1];
			r += share * (color >> 16 & 0xFF);
			g += share * (color >> 8 & 0xFF);
			b += share * (color & 0xFF);
		}

		return (int) Math.round(r) << 16 | (int) Math.round(g) << 8 | (int) Math.round(b);
	}

	/** The land of a biome on a world of this look (RGB). */
	static int land(PlanetBiome biome, WorldLook look) {
		boolean usual = look.palette() == WorldLook.Palette.NATURAL;

		// (The shares are the chunk generator's: UniverseChunkGenerator's surface, and what it strews about.)
		return switch (biome.surface()) {
			case GRASS, PODZOL -> SNOWY.contains(biome) ? biome.color() : look.plant(biome.color());
			case SAND -> usual ? biome.color() : tone(look, Blocks.SAND);
			case RED_SAND -> usual ? biome.color() : tone(look, Blocks.RED_SAND);
			case GRAVEL -> usual ? biome.color() : tone(look, Blocks.GRAVEL);
			case STONE -> usual ? biome.color() : mixed(look, Blocks.STONE, 0.75, Blocks.GRAVEL, 0.25);
			case ROCK -> usual ? biome.color() : crag(look);
			case RED_DUST -> usual ? biome.color() : mixed(look, Blocks.RED_SAND, 0.88, Blocks.TERRACOTTA, 0.06, Blocks.DYED_TERRACOTTA.pick(DyeColor.BROWN), 0.03, Blocks.GRANITE, 0.03);
			case RUST -> usual ? biome.color() : mixed(look, Blocks.RED_SAND, 0.9, Blocks.GRAVEL, 0.05, Blocks.BASALT, 0.03, Blocks.TERRACOTTA, 0.02);
			case CLOUD -> look.cloud(biome.color());
			case SNOW, MYCELIUM, NYLIUM, FROST -> biome.color();
		};
	}

	/** A shore of this biome's sea on a world of this look: a beach of whatever it is made of. */
	static int shore(PlanetBiome biome, WorldLook look, int usual) {
		return look.palette() == WorldLook.Palette.NATURAL ? usual : tone(look, switch (biome.surface()) {
			case RED_SAND, RED_DUST, RUST -> Blocks.RED_SAND;
			case GRAVEL, STONE, ROCK, FROST -> Blocks.GRAVEL;
			default -> Blocks.SAND;
		});
	}

	/** Bare rock on a world of this look. */
	static int crag(WorldLook look) {
		return look.palette() == WorldLook.Palette.NATURAL ? CRAG : mixed(look, Blocks.STONE, 0.78, Blocks.ANDESITE, 0.14, Blocks.CALCITE, 0.08);
	}

	/** Ground of the landforms' own (else, 0). */
	static int form(PlanetTerrain.Ground ground, WorldLook look) {
		return switch (ground) {
			case SALT -> 0xE1E2E2;
			case DARK_HILL -> 0x6C6D67;
			case BASALT -> 0x515156;
			case BLUE_ICE -> 0x7EADFC;
			case SAND -> tone(look, Blocks.SAND);
			case PLAIN, MESA, LIMESTONE -> 0;
		};
	}

	/**
	 * A moon's or an airless world's ground of this usual color ({@link dev.outercraft.worldgen.MoonGround#colorAt}), made of the world's own
	 * blocks: its light and dark kept, its stone's color for the usual stone's.
	 */
	static int rock(int rgb, WorldLook look) {
		if (look.palette() == WorldLook.Palette.NATURAL) {
			return rgb;
		}

		int stone = mixed(look, Blocks.STONE, 0.5, Blocks.ANDESITE, 0.25, Blocks.GRAVEL, 0.25);
		int r = shade(rgb >> 16 & 0xFF, stone >> 16 & 0xFF), g = shade(rgb >> 8 & 0xFF, stone >> 8 & 0xFF), b = shade(rgb & 0xFF, stone & 0xFF);
		return r << 16 | g << 8 | b;
	}

	/** A channel as light against the world's own stone as it was against the usual one (about 0x82), a part of it left as it was. */
	private static int shade(int channel, int stone) {
		return (int) Math.clamp(Math.round(0.25 * channel + 0.75 * stone * channel / 0x82), 0, 255);
	}
}
