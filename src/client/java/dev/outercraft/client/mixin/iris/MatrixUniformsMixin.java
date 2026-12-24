package dev.outercraft.client.mixin.iris;

import java.util.function.Supplier;

import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import net.irisshaders.iris.gl.uniform.UniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.uniforms.MatrixUniforms;

import dev.outercraft.client.compat.iris.PackAxes;
import dev.outercraft.client.compat.iris.PreviousView;

/**
 * A pack's view and shadow view matrices for the world's axes as it is given them (see {@link PackAxes}), and the last
 * frame's view for this frame's (see {@link PreviousView}). Their inverses Iris makes from them.
 */
@Mixin(value = MatrixUniforms.class, remap = false)
abstract class MatrixUniformsMixin {
	@ModifyVariable(method = {"addMatrix", "addShadowMatrix"}, at = @At("HEAD"), argsOnly = true)
	private static Supplier<Matrix4fc> outercraft$packAxes(Supplier<Matrix4fc> matrix, UniformHolder uniforms, String name, Supplier<Matrix4fc> same) {
		return name.equals("ModelView") ? () -> PackAxes.view(matrix.get()) : matrix;
	}

	@ModifyArg(method = "addMatrix", at = @At(value = "INVOKE",
			target = "Lnet/irisshaders/iris/gl/uniform/UniformHolder;uniformMatrix(Lnet/irisshaders/iris/gl/uniform/UniformUpdateFrequency;Ljava/lang/String;Ljava/util/function/Supplier;)Lnet/irisshaders/iris/gl/uniform/UniformHolder;"), index = 2)
	private static Supplier<Matrix4fc> outercraft$carriedOver(UniformUpdateFrequency often, String name, Supplier<Matrix4fc> matrix) {
		return name.equals("gbufferPreviousModelView") ? new PreviousView(() -> PackAxes.view(CapturedRenderingState.INSTANCE.getGbufferModelView())) : matrix;
	}
}
