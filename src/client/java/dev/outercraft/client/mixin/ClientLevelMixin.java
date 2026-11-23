package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;

import dev.outercraft.environment.LocalWeather;
import dev.outercraft.universe.UniverseDimension;

/**
 * The client asks its own question about rain and snow (for drawing them, their splashes and their
 * sound), past the level's one that {@code LevelMixin} answers: it gets the same answer, so none falls
 * on desert worlds, whose storms are dust.
 */
@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
	@Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
	private void outercraft$noRainOrSnowWhereDry(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> cir) {
		if (UniverseDimension.is((ClientLevel) (Object) this) && !LocalWeather.precipitates(pos.getX() + 0.5, pos.getZ() + 0.5)) {
			cir.setReturnValue(Biome.Precipitation.NONE);
		}
	}
}
