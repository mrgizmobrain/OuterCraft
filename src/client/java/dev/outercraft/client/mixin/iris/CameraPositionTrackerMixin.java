package dev.outercraft.client.mixin.iris;

import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.outercraft.client.compat.iris.PackAxes;

/**
 * Where a pack is told the camera is, and where it was a frame ago: in the world as the pack is given it, the last
 * frame's carried over from whatever map it was in (see {@link PackAxes}).
 */
@Mixin(targets = "net.irisshaders.iris.uniforms.CameraUniforms$CameraPositionTracker", remap = false)
abstract class CameraPositionTrackerMixin {
	@Shadow
	private Vector3d previousCameraPosition;
	@Shadow
	private Vector3d currentCameraPosition;
	@Shadow
	private Vector3d previousCameraPositionUnshifted;
	@Shadow
	private Vector3d currentCameraPositionUnshifted;

	@Inject(method = "update", at = @At("TAIL"))
	private void outercraft$packWorld(CallbackInfo ci) {
		if (PackAxes.active()) {
			currentCameraPosition = currentCameraPositionUnshifted = PackAxes.camera();
			previousCameraPosition = previousCameraPositionUnshifted = PackAxes.cameraBefore();
		}
	}
}
