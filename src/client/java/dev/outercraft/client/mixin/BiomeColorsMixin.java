package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.world.level.ColorResolver;

import dev.outercraft.client.render.PlanetTints;

/**
 * Phase 8e: the game's grass, leaf and water color resolvers, wrapped as they are made, so their colors are tinted by the
 * world they are on ({@link PlanetTints}). Everything that colors a block by its biome asks through these, the game's
 * meshing and Sodium's alike.
 */
@Mixin(BiomeColors.class)
abstract class BiomeColorsMixin {
	@Shadow
	@Final
	@Mutable
	public static ColorResolver GRASS_COLOR_RESOLVER;

	@Shadow
	@Final
	@Mutable
	public static ColorResolver FOLIAGE_COLOR_RESOLVER;

	@Shadow
	@Final
	@Mutable
	public static ColorResolver DRY_FOLIAGE_COLOR_RESOLVER;

	@Shadow
	@Final
	@Mutable
	public static ColorResolver WATER_COLOR_RESOLVER;

	@Inject(method = "<clinit>", at = @At("TAIL"))
	private static void outercraft$tintByWorld(CallbackInfo ci) {
		GRASS_COLOR_RESOLVER = new PlanetTints.Tinting(GRASS_COLOR_RESOLVER, PlanetTints.Kind.PLANT);
		FOLIAGE_COLOR_RESOLVER = new PlanetTints.Tinting(FOLIAGE_COLOR_RESOLVER, PlanetTints.Kind.PLANT);
		DRY_FOLIAGE_COLOR_RESOLVER = new PlanetTints.Tinting(DRY_FOLIAGE_COLOR_RESOLVER, PlanetTints.Kind.PLANT);
		WATER_COLOR_RESOLVER = new PlanetTints.Tinting(WATER_COLOR_RESOLVER, PlanetTints.Kind.WATER);
	}
}
