package dev.outercraft.universe;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;

import dev.outercraft.OuterCraft;

/** Recognizes the universe dimension, on both the server and the client. */
public final class UniverseDimension {
	public static final ResourceKey<DimensionType> TYPE = ResourceKey.create(Registries.DIMENSION_TYPE, OuterCraft.id("universe"));

	private UniverseDimension() {
	}

	public static boolean is(Level level) {
		return level.dimensionTypeRegistration().is(TYPE);
	}
}
