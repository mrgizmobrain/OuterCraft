package dev.outercraft.client.mixin;

import java.util.Deque;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;

import dev.outercraft.client.handoff.LightCatchUp;
import dev.outercraft.environment.LocalWeather;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.universe.UniverseDimension;

/**
 * The client asks its own question about rain and snow (for drawing them, their splashes and their
 * sound), past the level's one that {@code LevelMixin} answers: it gets the same answer, so none falls
 * on desert worlds, whose storms are dust. And its light updates are worked through a few milliseconds a frame
 * (see {@link LightCatchUp}).
 */
@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
	@Shadow
	@Final
	private Deque<Runnable> lightUpdateQueue;

	/** In OuterCraft's worlds, never all the light updates at once (see LightCatchUp). */
	@Inject(method = "pollLightUpdates", at = @At("HEAD"), cancellable = true)
	private void outercraft$lightWithinABudget(CallbackInfo ci) {
		ClientLevel self = (ClientLevel) (Object) this;

		if (UniverseDimension.is(self) || NetherLayers.is(self)) {
			ci.cancel();
			LightCatchUp.poll(lightUpdateQueue);
		}
	}

	/** A terraformed world's rain falls even where its ground's own climate has none. */
	@WrapOperation(method = "getPrecipitationAt", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/biome/Biome;getPrecipitationAt(Lnet/minecraft/core/BlockPos;I)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
	private Biome.Precipitation outercraft$terraformedRain(Biome biome, BlockPos pos, int seaLevel, Operation<Biome.Precipitation> original) {
		Biome.Precipitation own = original.call(biome, pos, seaLevel);
		return UniverseDimension.is((ClientLevel) (Object) this) ? LocalWeather.precipitation(biome, pos, seaLevel, own) : own;
	}

	@Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
	private void outercraft$noRainOrSnowWhereDry(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> cir) {
		if (UniverseDimension.is((ClientLevel) (Object) this) && !LocalWeather.precipitates(pos.getX() + 0.5, pos.getZ() + 0.5)) {
			cir.setReturnValue(Biome.Precipitation.NONE);
		}
	}
}
