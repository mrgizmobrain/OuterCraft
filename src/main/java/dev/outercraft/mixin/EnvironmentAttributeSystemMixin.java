package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.level.Level;

import dev.outercraft.environment.DayLayers;
import dev.outercraft.universe.UniverseDimension;

/** In the universe, the time-of-day and weather layers depend on the place asked about (see {@link DayLayers}). */
@Mixin(EnvironmentAttributeSystem.class)
abstract class EnvironmentAttributeSystemMixin {
	@Inject(method = "addDynamicLayers", at = @At("HEAD"), cancellable = true)
	private static void outercraft$localDay(EnvironmentAttributeSystem.Builder builder, Level level, CallbackInfo ci) {
		if (UniverseDimension.is(level)) {
			DayLayers.install(builder, level);
			ci.cancel();
		}
	}
}
