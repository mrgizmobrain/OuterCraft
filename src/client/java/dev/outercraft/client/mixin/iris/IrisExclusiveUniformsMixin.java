package dev.outercraft.client.mixin.iris;

import java.util.function.Supplier;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.uniforms.IrisExclusiveUniforms;

import dev.outercraft.client.compat.iris.PackAxes;

/** What Iris tells packs of the player in the world's axes (where their eyes are, which way they look), in the axes the pack is given (see {@link PackAxes}). */
@Mixin(value = IrisExclusiveUniforms.class, remap = false)
abstract class IrisExclusiveUniformsMixin {
	@ModifyArg(method = "addIrisExclusiveUniforms", at = @At(value = "INVOKE",
			target = "Lnet/irisshaders/iris/gl/uniform/UniformHolder;uniform3d(Lnet/irisshaders/iris/gl/uniform/UniformUpdateFrequency;Ljava/lang/String;Ljava/util/function/Supplier;)Lnet/irisshaders/iris/gl/uniform/UniformHolder;"), index = 2)
	private static Supplier<Vector3d> outercraft$packAxes(UniformUpdateFrequency often, String name, Supplier<Vector3d> value) {
		return name.equals("eyePosition") ? () -> PackAxes.place(value.get()) : () -> PackAxes.direction(value.get());
	}

	/** The middle of the block being looked at, from the camera ({@code currentSelectedBlockPos}, the only one of these). */
	@ModifyArg(method = "addIrisExclusiveUniforms", at = @At(value = "INVOKE",
			target = "Lnet/irisshaders/iris/gl/uniform/UniformHolder;uniform3f(Lnet/irisshaders/iris/gl/uniform/UniformUpdateFrequency;Ljava/lang/String;Ljava/util/function/Supplier;)Lnet/irisshaders/iris/gl/uniform/UniformHolder;"), index = 2)
	private static Supplier<Vector3f> outercraft$lookedAt(UniformUpdateFrequency often, String name, Supplier<Vector3f> value) {
		return () -> {
			Vector3f at = value.get();
			// None: a place no block looked at is at.
			return at.x == -256 && at.y == -256 && at.z == -256 ? at : new Vector3f(PackAxes.direction(new Vector3d(at)));
		};
	}
}
