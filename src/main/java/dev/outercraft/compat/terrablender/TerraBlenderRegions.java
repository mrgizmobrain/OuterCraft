package dev.outercraft.compat.terrablender;

import java.util.ArrayList;
import java.util.List;

import com.mojang.datafixers.util.Pair;
import org.jspecify.annotations.Nullable;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;

import terrablender.api.Region;
import terrablender.api.RegionType;
import terrablender.api.Regions;

import dev.outercraft.worldgen.ModdedBiomes;

/**
 * TerraBlender's overworld regions (those of Biomes O' Plenty and other mods made with it), for the
 * planets (see {@link ModdedBiomes}). TerraBlender itself only reaches the game's own kind of biome
 * source, so the planets read its regions as it does: each a table of biomes by climate with a share of
 * the world; a region that adds nothing (TerraBlender's own, for the overworld) is the overworld's table.
 */
public final class TerraBlenderRegions {
	private TerraBlenderRegions() {
	}

	public static List<ModdedBiomes.RegionTable> regions(RegistryAccess access) {
		Registry<Biome> biomes = access.lookupOrThrow(Registries.BIOME);
		List<ModdedBiomes.RegionTable> tables = new ArrayList<>();

		for (Region region : Regions.get(RegionType.OVERWORLD)) {
			List<Pair<Climate.ParameterPoint, ResourceKey<Biome>>> added = new ArrayList<>();
			region.addBiomes(biomes, added::add);
			List<Pair<Climate.ParameterPoint, @Nullable Holder<Biome>>> entries = new ArrayList<>();

			for (Pair<Climate.ParameterPoint, ResourceKey<Biome>> pair : added) {
				if (pair.getSecond() == null || pair.getSecond().equals(Region.DEFERRED_PLACEHOLDER)) {
					entries.add(Pair.of(pair.getFirst(), null));
				} else {
					biomes.get(pair.getSecond()).ifPresent(h -> entries.add(Pair.of(pair.getFirst(), h)));
				}
			}

			tables.add(new ModdedBiomes.RegionTable(region.getName().toString(), entries.isEmpty() ? null : new Climate.ParameterList<>(entries), region.getWeight()));
		}

		return tables;
	}
}
