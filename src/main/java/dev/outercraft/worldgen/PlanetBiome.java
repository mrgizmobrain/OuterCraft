package dev.outercraft.worldgen;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;

/**
 * The biomes planets are made of: the game's own (with their trees, plants, animals, weather and
 * colors), plus OuterCraft's own lifeless ones for moons and lifeless worlds. Pure data, so clients
 * can color distant planets by biome without the game's biome registry.
 */
public enum PlanetBiome {
	PLAINS("minecraft:plains", Surface.GRASS, 0x8DB360),
	SUNFLOWER_PLAINS("minecraft:sunflower_plains", Surface.GRASS, 0x92B85E),
	FOREST("minecraft:forest", Surface.GRASS, 0x5E9A3C),
	FLOWER_FOREST("minecraft:flower_forest", Surface.GRASS, 0x6BA545),
	BIRCH_FOREST("minecraft:birch_forest", Surface.GRASS, 0x76A456),
	DARK_FOREST("minecraft:dark_forest", Surface.GRASS, 0x3F6A2A),
	TAIGA("minecraft:taiga", Surface.GRASS, 0x5F8A5A),
	OLD_GROWTH_SPRUCE_TAIGA("minecraft:old_growth_spruce_taiga", Surface.PODZOL, 0x55724A),
	SNOWY_PLAINS("minecraft:snowy_plains", Surface.GRASS, 0xEEF2F5),
	SNOWY_TAIGA("minecraft:snowy_taiga", Surface.GRASS, 0xD5DFDD),
	ICE_SPIKES("minecraft:ice_spikes", Surface.SNOW, 0xDCEAF7),
	SNOWY_SLOPES("minecraft:snowy_slopes", Surface.SNOW, 0xF2F5F8),
	MEADOW("minecraft:meadow", Surface.GRASS, 0x84B868),
	/** Snowy spruce woods on cold mountainsides. */
	GROVE("minecraft:grove", Surface.GRASS, 0xC4D3CA),
	/** Steep grassy mountainsides between bare crags. */
	WINDSWEPT_HILLS("minecraft:windswept_hills", Surface.GRASS, 0x7E9A70),
	/** The highest, coldest peaks: snow and ice. */
	FROZEN_PEAKS("minecraft:frozen_peaks", Surface.SNOW, 0xE4EEF8),
	/** Sharp snowy crests. */
	JAGGED_PEAKS("minecraft:jagged_peaks", Surface.SNOW, 0xF4F6F8),
	/** Peaks too warm for snow: bare rock. */
	STONY_PEAKS("minecraft:stony_peaks", Surface.ROCK, 0x8F8C88),
	SAVANNA("minecraft:savanna", Surface.GRASS, 0xB2A957),
	DESERT("minecraft:desert", Surface.SAND, 0xDCCF9E),
	BADLANDS("minecraft:badlands", Surface.RED_SAND, 0xBE6A33),
	SPARSE_JUNGLE("minecraft:sparse_jungle", Surface.GRASS, 0x5DB43A),
	JUNGLE("minecraft:jungle", Surface.GRASS, 0x3F9A2A),
	SWAMP("minecraft:swamp", Surface.GRASS, 0x5A6B3A),
	FROZEN_OCEAN("minecraft:frozen_ocean", Surface.GRAVEL, 0xB4CBEA),
	COLD_OCEAN("minecraft:cold_ocean", Surface.GRAVEL, 0x3D57D6),
	OCEAN("minecraft:ocean", Surface.SAND, 0x3F76E4),
	LUKEWARM_OCEAN("minecraft:lukewarm_ocean", Surface.SAND, 0x45ADF2),
	WARM_OCEAN("minecraft:warm_ocean", Surface.SAND, 0x43D5EE),
	/** An ocean world's deep seas (see {@link PlanetClimate#deep}). */
	DEEP_FROZEN_OCEAN("minecraft:deep_frozen_ocean", Surface.GRAVEL, 0xA4BCDE),
	DEEP_COLD_OCEAN("minecraft:deep_cold_ocean", Surface.GRAVEL, 0x2E45B8),
	DEEP_OCEAN("minecraft:deep_ocean", Surface.GRAVEL, 0x2F5CC4),
	DEEP_LUKEWARM_OCEAN("minecraft:deep_lukewarm_ocean", Surface.SAND, 0x3A92D0),
	/** Most of most desert worlds: cold, dry, rusty ground, as Mars is, with dead bushes and a few rabbits. */
	COLD_DESERT("outercraft:cold_desert", Surface.RUST, 0xB0633A),
	LUSH_CAVES("minecraft:lush_caves", Surface.GRASS, 0x5E9A3C),
	DRIPSTONE_CAVES("minecraft:dripstone_caves", Surface.GRASS, 0x8A7A6A),
	/** Under hothouses: the game's own sulfur caves (see {@link SulfurCaves}). */
	SULFUR_CAVES("minecraft:sulfur_caves", Surface.STONE, 0xC9B23A),
	/** Moons and scorched worlds: bare rock and gravel, nothing living. */
	BARREN("outercraft:barren", Surface.STONE, 0x8C8A86),
	/** Hothouses, under their toxic haze: red dust, terracotta and red rock, nothing living (but in the sulfur caves below). */
	RED_WASTE("outercraft:red_waste", Surface.RED_DUST, 0xA9532F),
	/** Frozen worlds' surface: snow and ice, nothing living (their life is in the caverns below). */
	FROZEN_WASTE("outercraft:frozen_waste", Surface.FROST, 0xE3EBF3),
	/** Gas giants: banks of cloud, nothing living. */
	CLOUD_DECK("outercraft:cloud_deck", Surface.CLOUD, 0xEDE6D6),
	// The rest of the game's overworld biomes of the surface, for land shaped by its own recipe (Phase 8b: VanillaShape).
	// (Last, so the biomes before keep their numbers.)
	RIVER("minecraft:river", Surface.GRASS, 0x3F76E4),
	FROZEN_RIVER("minecraft:frozen_river", Surface.SNOW, 0xA9C3E6),
	BEACH("minecraft:beach", Surface.SAND, 0xE4D8A6),
	SNOWY_BEACH("minecraft:snowy_beach", Surface.SAND, 0xEEEADC),
	/** Bare rock where mountains meet the sea. */
	STONY_SHORE("minecraft:stony_shore", Surface.ROCK, 0x8A8884),
	MUSHROOM_FIELDS("minecraft:mushroom_fields", Surface.MYCELIUM, 0x8E7C8E),
	MANGROVE_SWAMP("minecraft:mangrove_swamp", Surface.GRASS, 0x4E6A35),
	OLD_GROWTH_BIRCH_FOREST("minecraft:old_growth_birch_forest", Surface.GRASS, 0x6FA050),
	OLD_GROWTH_PINE_TAIGA("minecraft:old_growth_pine_taiga", Surface.PODZOL, 0x5A7550),
	PALE_GARDEN("minecraft:pale_garden", Surface.GRASS, 0x9AA29A),
	DAPPLED_FOREST("minecraft:dappled_forest", Surface.GRASS, 0x6E9E48),
	CHERRY_GROVE("minecraft:cherry_grove", Surface.GRASS, 0xD6A8BA),
	SAVANNA_PLATEAU("minecraft:savanna_plateau", Surface.GRASS, 0xA9A058),
	WINDSWEPT_SAVANNA("minecraft:windswept_savanna", Surface.GRASS, 0x9E9A5E),
	WINDSWEPT_FOREST("minecraft:windswept_forest", Surface.GRASS, 0x5E7E58),
	WINDSWEPT_GRAVELLY_HILLS("minecraft:windswept_gravelly_hills", Surface.GRAVEL, 0x88857F),
	BAMBOO_JUNGLE("minecraft:bamboo_jungle", Surface.GRASS, 0x4CA030),
	ERODED_BADLANDS("minecraft:eroded_badlands", Surface.RED_SAND, 0xC0703A),
	WOODED_BADLANDS("minecraft:wooded_badlands", Surface.RED_SAND, 0xA8703A),
	/** Phase 8f: a fungal world's forests: huge crimson and warped fungi on nylium, giant mushrooms on mycelium, spores in the air. */
	FUNGAL_FOREST("outercraft:fungal_forest", Surface.NYLIUM, 0x7A3A52);

	/** All of them, in order (values() copies its array each call: once for every column of far ground, 2026-12-20). */
	private static final PlanetBiome[] ALL = values();

	/** The biome by its place in the order ({@link #ordinal()}). */
	public static PlanetBiome byOrdinal(int ordinal) {
		return ALL[ordinal];
	}

	/** What a column's top few blocks are made of. */
	public enum Surface {
		GRASS,
		PODZOL,
		SNOW,
		SAND,
		RED_SAND,
		GRAVEL,
		/** Bare rock strewn with gravel (moons). */
		STONE,
		/** Bare rock streaked with lighter stone (warm peaks). */
		ROCK,
		/** Red sand strewn with terracotta and granite, red rock in bands on cliffs (hothouses). */
		RED_DUST,
		/** Rusty red sand strewn with gravel and dark rock, cliffs in bands of basalt and red stone (cold deserts). */
		RUST,
		/** Mycelium over dirt (mushroom fields). */
		MYCELIUM,
		/** Crimson and warped nylium in patches, with mycelium between, over netherrack (fungal forests). */
		NYLIUM,
		/** Snow and wind-scoured ice (frozen worlds). */
		FROST,
		/** Cloud, as snow blocks (gas giants). */
		CLOUD
	}

	private final String key;
	private final Surface surface;
	private final int color;

	PlanetBiome(String key, Surface surface, int color) {
		this.key = key;
		this.surface = surface;
		this.color = color;
	}

	private static final Map<String, PlanetBiome> BY_KEY = new HashMap<>();

	static {
		for (PlanetBiome biome : values()) {
			BY_KEY.put(biome.key, biome);
		}
	}

	/** The biome with this registry name, or null for one not of planets. */
	public static @Nullable PlanetBiome byKey(String key) {
		return BY_KEY.get(key);
	}

	/** The same by the game's own keys, which there is one each of: worked out once, as the climate asks for every column. */
	private static final Map<ResourceKey<Biome>, Optional<PlanetBiome>> BY_REAL_KEY = new ConcurrentHashMap<>();

	/** The biome the game knows by this key, or null for one not of planets. */
	public static @Nullable PlanetBiome byKey(ResourceKey<Biome> key) {
		return BY_REAL_KEY.computeIfAbsent(key, k -> Optional.ofNullable(byKey(k.identifier().toString()))).orElse(null);
	}

	/** The biome's registry name. */
	public String key() {
		return key;
	}

	public Surface surface() {
		return surface;
	}

	/** Roughly what the biome looks like from far away (RGB), for the simplified model of a planet. */
	public int color() {
		return color;
	}

	/** OuterCraft's own biomes of lifeless ground: no animals, no plants. */
	public boolean lifeless() {
		return this == BARREN || this == RED_WASTE || this == FROZEN_WASTE || this == CLOUD_DECK;
	}

	public boolean isCave() {
		return this == LUSH_CAVES || this == DRIPSTONE_CAVES || this == SULFUR_CAVES;
	}
}
