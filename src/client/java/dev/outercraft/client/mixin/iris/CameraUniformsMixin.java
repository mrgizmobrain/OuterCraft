package dev.outercraft.client.mixin.iris;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.irisshaders.iris.uniforms.CameraUniforms;

import dev.outercraft.client.compat.iris.IrisSky;

/**
 * The pack's {@code far}, where its fog at the edge of the drawn world is thickest, pushed out in the
 * universe to as far as OuterCraft draws the ground (asked for on 2026-12-07): packs fog everything
 * past the loaded chunks away, which hid the far ground, or laid a haze over it unlike the real ground's.
 */
@Mixin(value = CameraUniforms.class, remap = false)
abstract class CameraUniformsMixin {
	@Inject(method = "getRenderDistanceInBlocks", at = @At("RETURN"), cancellable = true)
	private static void outercraft$farGround(CallbackInfoReturnable<Integer> cir) {
		int far = IrisSky.farGround();

		if (far > cir.getReturnValueI()) {
			cir.setReturnValue(far);
		}
	}
}
