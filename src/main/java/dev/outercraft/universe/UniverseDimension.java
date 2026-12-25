package dev.outercraft.universe;

import java.util.Set;
import java.util.stream.Collectors;

import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.WorldDimensions;

import org.jspecify.annotations.Nullable;

import dev.outercraft.OuterCraft;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/** Recognizes the universe dimension, on both the server and the client. */
public final class UniverseDimension {
	/** The dimension type worlds of the original size use. */
	public static final ResourceKey<DimensionType> TYPE = type(WorldScale.BANDS.get(0));

	/** One dimension type per world height ({@link WorldScale#BANDS}): the universe is any of them. */
	private static final Set<ResourceKey<DimensionType>> TYPES = WorldScale.BANDS.stream().map(UniverseDimension::type).collect(Collectors.toUnmodifiableSet());

	private UniverseDimension() {
	}

	/** The dimension type of a world height. */
	public static ResourceKey<DimensionType> type(WorldScale.Band band) {
		return ResourceKey.create(Registries.DIMENSION_TYPE, OuterCraft.id(band.id()));
	}

	public static boolean is(Level level) {
		return level.dimensionTypeRegistration().unwrapKey().map(TYPES::contains).orElse(false);
	}

	/**
	 * A new world's dimensions with its universe made this size (see {@link WorldScale}): a generator of
	 * that size, in a dimension type tall enough for it. As the world-size slider does on the
	 * world-creation screen, and a dedicated server with {@code outercraft-world-size} (and {@code outercraft-orbit-size}, and
	 * {@code outercraft-harsh-start}) in its {@code server.properties}.
	 */
	public static WorldDimensions sized(HolderLookup.Provider registries, WorldDimensions dimensions, double scale) {
		return sized(registries, dimensions, scale, WorldScale.ORBITS_DEFAULT);
	}

	/** {@link #sized(HolderLookup.Provider, WorldDimensions, double)} with an orbit size too ({@link WorldScale#ORBITS_DEFAULT}). */
	public static WorldDimensions sized(HolderLookup.Provider registries, WorldDimensions dimensions, double scale, double orbits) {
		return sized(registries, dimensions, scale, orbits, SystemGenerator.RULES_CURRENT);
	}

	/** {@link #sized(HolderLookup.Provider, WorldDimensions, double, double)} with the system's rules too ({@link SystemGenerator#RULES_CURRENT}). */
	public static WorldDimensions sized(HolderLookup.Provider registries, WorldDimensions dimensions, double scale, double orbits, int rules) {
		return sized(registries, dimensions, scale, orbits, rules, false);
	}

	/** {@link #sized(HolderLookup.Provider, WorldDimensions, double, double, int)} whose players begin on a harsh world, if {@code harshStart} ({@link HarshStart}). */
	public static WorldDimensions sized(HolderLookup.Provider registries, WorldDimensions dimensions, double scale, double orbits, int rules, boolean harshStart) {
		Holder<DimensionType> type = registries.lookupOrThrow(Registries.DIMENSION_TYPE).getOrThrow(type(WorldScale.band(scale)));
		UniverseChunkGenerator generator = new UniverseChunkGenerator(registries.lookupOrThrow(Registries.BIOME), scale, orbits, rules,
				UniverseChunkGenerator.LAYOUT_CURRENT, 0, harshStart);
		return new WorldDimensions(WorldDimensions.withOverworld(dimensions.dimensions(), type, generator));
	}

	/**
	 * The universe a level is made of, or null for a level that is not a universe dimension: on a server the one its
	 * generator builds, on a client the one it was told of. Each universe dimension has its own (Phase 7c.3), so that
	 * other galaxies can be dimensions of their own.
	 */
	public static @Nullable Universe of(@Nullable Level level) {
		if (level == null || !is(level)) {
			return null;
		}

		return level instanceof ServerLevel server && server.getChunkSource().getGenerator() instanceof UniverseChunkGenerator generator ? generator.universe()
				: Universe.layout();
	}

	/** The universe a server's world is made of: the one its generator builds (seed and size). */
	public static Universe universe(ServerLevel level) {
		return level.getChunkSource().getGenerator() instanceof UniverseChunkGenerator generator ? generator.universe() : Universe.layout();
	}
}
