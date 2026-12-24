package dev.outercraft.client.mixin.iris;

import java.util.function.Supplier;

import org.joml.Vector3f;
import org.joml.Vector3i;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.uniforms.CameraUniforms;

import dev.outercraft.client.compat.iris.IrisSky;
import dev.outercraft.client.compat.iris.PackAxes;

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

	/** The camera's place in whole blocks and what is over, which Iris reads apart from the rest (see {@code CameraPositionTrackerMixin}). */
	@ModifyArg(method = "addCameraUniforms", at = @At(value = "INVOKE",
			target = "Lnet/irisshaders/iris/gl/uniform/UniformHolder;uniform3i(Lnet/irisshaders/iris/gl/uniform/UniformUpdateFrequency;Ljava/lang/String;Ljava/util/function/Supplier;)Lnet/irisshaders/iris/gl/uniform/UniformHolder;"), index = 2)
	private static Supplier<Vector3i> outercraft$wholeBlocks(UniformUpdateFrequency often, String name, Supplier<Vector3i> value) {
		return name.equals("cameraPositionInt") ? () -> PackAxes.active() ? CameraUniforms.getCameraPositionInt(PackAxes.camera()) : value.get() : value;
	}

	@ModifyArg(method = "addCameraUniforms", at = @At(value = "INVOKE",
			target = "Lnet/irisshaders/iris/gl/uniform/UniformHolder;uniform3f(Lnet/irisshaders/iris/gl/uniform/UniformUpdateFrequency;Ljava/lang/String;Ljava/util/function/Supplier;)Lnet/irisshaders/iris/gl/uniform/UniformHolder;"), index = 2)
	private static Supplier<Vector3f> outercraft$overWholeBlocks(UniformUpdateFrequency often, String name, Supplier<Vector3f> value) {
		return name.equals("cameraPositionFract") ? () -> PackAxes.active() ? CameraUniforms.getCameraPositionFract(PackAxes.camera()) : value.get() : value;
	}
}
