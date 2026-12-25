package dev.outercraft.worldgen;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import com.mojang.datafixers.util.Pair;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;
import dev.outercraft.compat.terrablender.TerraBlenderRegions;

/**
 * Biome mods on planets. The game picks the overworld's biomes from a table, by its climate values
 * (temperature, humidity, how far inland, how worn down, how odd, how deep); biome mods add theirs
 * there: Terralith (and other data packs) by giving the overworld a table of their own, mods made with
 * TerraBlender (Biomes O' Plenty) by adding regions with tables of their own. A planet has a climate
 * of its own ({@link PlanetClimate}); on living worlds' land its values are looked up in that table,
 * so modded biomes grow there in the climates they were made for.
 *
 * <p>Only when the table holds biomes from outside the game: with the game's own, the planets keep
 * OuterCraft's own choice, which was made for them. Seas, shores, rivers and caves stay OuterCraft's,
 * as does the ground's surface (its sand, snow or grass): a modded biome brings its plants, trees,
 * rocks, colors and animals.
 */
public final class ModdedBiomes {
	/**
	 * One table, with its share of the world; null for the overworld's own. Entries with no biome
	 * (TerraBlender's placeholder) take the overworld's.
	 */
	public record RegionTable(String name, Climate.@Nullable ParameterList<@Nullable Holder<Biome>> biomes, int weight) {
	}

	private static volatile @Nullable ModdedBiomes current;

	private final Climate.ParameterList<Holder<Biome>> base;
	private final List<RegionTable> regions;
	private final int totalWeight;
	private final Set<Holder<Biome>> all;

	private ModdedBiomes(Climate.ParameterList<Holder<Biome>> base, List<RegionTable> regions, Set<Holder<Biome>> all) {
		this.base = base;
		this.regions = List.copyOf(regions);
		this.totalWeight = regions.stream().mapToInt(RegionTable::weight).sum();
		this.all = all;
	}

	/** The running server's modded table, or null if there is none (or only the game's own biomes). */
	public static @Nullable ModdedBiomes current() {
		return current;
	}

	public static void init() {
		ServerLifecycleEvents.SERVER_STARTING.register(server -> current = of(server.registryAccess()));
		WorldMemory.ofServer(() -> current = null);
	}

	static @Nullable ModdedBiomes of(RegistryAccess access) {
		Climate.ParameterList<Holder<Biome>> base = access.lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST).get(MultiNoiseBiomeSourceParameterLists.OVERWORLD)
				.map(h -> h.value().parameters()).orElse(null);

		if (base == null) {
			return null;
		}

		List<RegionTable> regions = new ArrayList<>();

		if (FabricLoader.getInstance().isModLoaded("terrablender")) {
			try {
				regions.addAll(TerraBlenderRegions.regions(access));
			} catch (RuntimeException | LinkageError e) {
				OuterCraft.LOGGER.warn("TerraBlender's regions could not be read; planets use the overworld's table alone", e);
				regions.clear();
			}
		}

		regions.removeIf(r -> r.weight() <= 0);

		if (regions.isEmpty()) {
			regions.add(new RegionTable("overworld", null, 1));
		}

		Set<Holder<Biome>> all = new LinkedHashSet<>();
		base.values().forEach(p -> all.add(p.getSecond()));

		for (RegionTable region : regions) {
			if (region.biomes() != null) {
				for (Pair<Climate.ParameterPoint, @Nullable Holder<Biome>> p : region.biomes().values()) {
					if (p.getSecond() != null) {
						all.add(p.getSecond());
					}
				}
			}
		}

		long modded = all.stream().filter(h -> h.unwrapKey().map(k -> !k.identifier().getNamespace().equals("minecraft")).orElse(true)).count();

		if (modded == 0) {
			return null;
		}

		OuterCraft.LOGGER.info("Planets take biomes from the overworld's table: {} biomes, {} of them from mods, in {} region(s) ({})", all.size(), modded, regions.size(),
				String.join(", ", regions.stream().map(RegionTable::name).toList()));
		return new ModdedBiomes(base, regions, all);
	}

	/** Every biome the table may give: the planets' biome source must name them all. */
	public Set<Holder<Biome>> biomes() {
		return all;
	}

	/**
	 * The biome for a place on land with these climate values, in the region at {@code pick} (0 to 1,
	 * the same over a wide area), or null where the planet keeps its own: a sea, a shore or a river (OuterCraft
	 * makes its own seas and shores), or a biome of another dimension.
	 */
	public @Nullable Holder<Biome> landBiome(Climate.TargetPoint target, double pick) {
		RegionTable region = regions.getFirst();

		if (regions.size() > 1) {
			double at = Math.clamp(pick, 0, 0.999999) * totalWeight;

			for (RegionTable r : regions) {
				at -= r.weight();

				if (at < 0) {
					region = r;
					break;
				}
			}
		}

		Holder<Biome> biome = region.biomes() == null ? null : region.biomes().findValue(target);

		if (biome == null) {
			biome = base.findValue(target);
		}

		if (biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_DEEP_OCEAN) || biome.is(BiomeTags.IS_RIVER) || biome.is(BiomeTags.IS_BEACH) || biome.is(BiomeTags.IS_NETHER)
				|| biome.is(BiomeTags.IS_END)) {
			return null;
		}

		return biome;
	}
}
