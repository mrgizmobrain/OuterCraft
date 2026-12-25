package dev.outercraft.mixin;

import java.util.Properties;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.HolderLookup;
import net.minecraft.server.dedicated.DedicatedServerProperties;
import net.minecraft.server.dedicated.Settings;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldDimensions;

import dev.outercraft.OuterCraft;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.WorldScale;
import dev.outercraft.worldgen.UniverseChunkGenerator;

/**
 * A dedicated server's world size: {@code outercraft-world-size} in {@code server.properties} (with
 * {@code level-type=outercraft:universe}) makes a new world that size, as the world-size slider does on
 * the world-creation screen, which a server has not got. Any size from {@link WorldScale#MIN} to
 * {@link WorldScale#MAX}; {@link WorldScale#DEFAULT} if left out. Likewise {@code outercraft-orbit-size}, how
 * far apart its bodies are as a share of the usual ({@link WorldScale#ORBITS_MIN} to {@link WorldScale#ORBITS_MAX},
 * 1 if left out); and {@code outercraft-harsh-start=true} has its players begin on a harsh world ({@link dev.outercraft.universe.HarshStart}).
 * Only a new world takes them: a world keeps what it was made with.
 */
@Mixin(DedicatedServerProperties.class)
abstract class DedicatedServerPropertiesMixin extends Settings<DedicatedServerProperties> {
	private DedicatedServerPropertiesMixin(Properties properties) {
		super(properties);
	}

	@Inject(method = "createDimensions", at = @At("RETURN"), cancellable = true)
	private void outercraft$worldSize(HolderLookup.Provider registries, CallbackInfoReturnable<WorldDimensions> cir) {
		WorldDimensions dimensions = cir.getReturnValue();
		LevelStem overworld = dimensions.dimensions().get(LevelStem.OVERWORLD);

		if (overworld == null || !(overworld.generator() instanceof UniverseChunkGenerator)) {
			return;
		}

		String setting = properties.getProperty(WorldScale.SERVER_PROPERTY, Double.toString(WorldScale.DEFAULT)).trim();
		double scale;

		try {
			scale = Double.parseDouble(setting);
		} catch (NumberFormatException e) {
			scale = Double.NaN;
		}

		if (!(scale >= WorldScale.MIN && scale <= WorldScale.MAX)) {
			OuterCraft.LOGGER.warn("{} in server.properties is {}: it must be a size from {} to {}; making a {}x world", WorldScale.SERVER_PROPERTY, setting,
					WorldScale.MIN, WorldScale.MAX, WorldScale.DEFAULT);
			scale = WorldScale.DEFAULT;
		}

		String orbitSetting = properties.getProperty(WorldScale.SERVER_ORBITS_PROPERTY, Double.toString(WorldScale.ORBITS_DEFAULT)).trim();
		double orbits;

		try {
			orbits = Double.parseDouble(orbitSetting);
		} catch (NumberFormatException e) {
			orbits = Double.NaN;
		}

		if (!(orbits >= WorldScale.ORBITS_MIN && orbits <= WorldScale.ORBITS_MAX)) {
			OuterCraft.LOGGER.warn("{} in server.properties is {}: it must be from {} to {}; making orbits of the usual size", WorldScale.SERVER_ORBITS_PROPERTY,
					orbitSetting, WorldScale.ORBITS_MIN, WorldScale.ORBITS_MAX);
			orbits = WorldScale.ORBITS_DEFAULT;
		}

		boolean harsh = Boolean.parseBoolean(properties.getProperty(WorldScale.SERVER_HARSH_PROPERTY, "false").trim());
		OuterCraft.LOGGER.info("Making a new {}x universe with orbits {}x the usual size{} ({}, {} and {} in server.properties)", scale, orbits,
				harsh ? " and a harsh start" : "", WorldScale.SERVER_PROPERTY, WorldScale.SERVER_ORBITS_PROPERTY, WorldScale.SERVER_HARSH_PROPERTY);
		cir.setReturnValue(UniverseDimension.sized(registries, dimensions, scale, orbits, SystemGenerator.RULES_CURRENT, harsh));
	}
}
