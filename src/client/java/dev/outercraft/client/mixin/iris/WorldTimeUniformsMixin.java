package dev.outercraft.client.mixin.iris;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.outercraft.client.compat.iris.IrisSky;

/**
 * The time of day packs are given ({@code worldTime}) where the camera is: Iris reads it off the game's clock, one for the whole
 * universe, and packs color their light by it (so that BSL's noon was golden and Complementary's off, seen on 2026-12-23).
 */
@Mixin(targets = {"net.irisshaders.iris.uniforms.WorldTimeUniforms", "net.irisshaders.iris.uniforms.HardcodedCustomUniforms"}, remap = false)
abstract class WorldTimeUniformsMixin {
	@Inject(method = "getWorldDayTime", at = @At("HEAD"), cancellable = true)
	private static void outercraft$localTime(CallbackInfoReturnable<Integer> cir) {
		int time = IrisSky.localTime();

		if (time >= 0) {
			cir.setReturnValue(time);
		}
	}
}
