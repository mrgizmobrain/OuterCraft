package dev.outercraft.client.mixin.sodium;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.caffeinemc.mods.sodium.client.model.light.data.ArrayLightDataCache;
import net.caffeinemc.mods.sodium.client.model.light.data.LightDataAccess;

/**
 * Sodium keeps the light round the section being built in a small box. A neighboring face's fluid is
 * built where that face stores it (see {@code FluidTurn}), far outside the box: its light is worked
 * out without the box (which would otherwise read past its end, or another cell's entry).
 */
@Mixin(ArrayLightDataCache.class)
abstract class ArrayLightDataCacheMixin extends LightDataAccess {
	@Shadow
	private int xOffset;

	@Shadow
	private int yOffset;

	@Shadow
	private int zOffset;

	@Inject(method = "get", at = @At("HEAD"), cancellable = true)
	private void outercraft$outsideTheBox(int x, int y, int z, CallbackInfoReturnable<Integer> cir) {
		int dx = x - xOffset, dy = y - yOffset, dz = z - zOffset;

		if ((dx | dy | dz) < 0 || dx >= 20 || dy >= 20 || dz >= 20) {
			cir.setReturnValue(compute(x, y, z));
		}
	}
}
