package dev.outercraft.client.mixin.iris;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.irisshaders.iris.gl.uniform.UniformHolder;
import net.irisshaders.iris.gl.uniform.UniformUpdateFrequency;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.uniforms.CelestialUniforms;

import dev.outercraft.client.compat.iris.IrisSky;
import dev.outercraft.client.compat.iris.PackAxes;
import dev.outercraft.client.render.CloudShellRenderer;
import dev.outercraft.compat.shaderpacks.PackSourcePatches;

/**
 * The sun (and the moon, opposite it, as the game has it) where the star really is, for the pack's
 * {@code sunPosition}, {@code moonPosition} and {@code shadowLightPosition}, in view space and in the
 * world's axes.
 */
@Mixin(value = CelestialUniforms.class, remap = false)
abstract class CelestialUniformsMixin {
	@Inject(method = "getCelestialPosition", at = @At("HEAD"), cancellable = true)
	private void outercraft$realStar(boolean sun, float distance, CallbackInfoReturnable<Vector4f> cir) {
		Vector3f star = IrisSky.star();

		if (star != null) {
			float d = Math.abs(distance) * (sun ? 1 : -1);
			cir.setReturnValue(new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView()).transform(new Vector4f(star.x * d, star.y * d, star.z * d, 1)));
		}
	}

	@Inject(method = "getCelestialPositionInWorldSpace", at = @At("HEAD"), cancellable = true)
	private void outercraft$realStarInWorld(boolean sun, float distance, CallbackInfoReturnable<Vector4f> cir) {
		Vector3f star = IrisSky.star();

		if (star != null) {
			float d = Math.abs(distance) * (sun ? 1 : -1);
			cir.setReturnValue(new Vector4f(star.x * d, star.y * d, star.z * d, 0));
		}
	}

	/** The sun's angle (and with it whether it is day) by the time of day at the camera, which goes smoothly over a planet's edges. */
	@Inject(method = "getSunAngle", at = @At("HEAD"), cancellable = true)
	private static void outercraft$localAngle(boolean sun, CallbackInfoReturnable<Float> cir) {
		float angle = IrisSky.angle(sun);

		if (angle >= 0) {
			cir.setReturnValue(angle);
		}
	}

	/** Up at the camera, in view space, as packs that take it from the view matrix are given it ({@link PackSourcePatches#UP}): Sildur's reads {@code upPosition}. */
	@Inject(method = "getUpPosition", at = @At("HEAD"), cancellable = true)
	private static void outercraft$packsUp(CallbackInfoReturnable<Vector4f> cir) {
		if (IrisSky.star() != null) {
			cir.setReturnValue(new Vector4f(outercraft$up().mul(100), 0));
		}
	}

	@Unique
	private static Vector3f outercraft$up() {
		return new Matrix4f(CapturedRenderingState.INSTANCE.getGbufferModelView()).transformDirection(IrisSky.up()).normalize();
	}

	/** Tells packs whose sun OuterCraft rewrote to read {@code sunPosition} when to (see {@link PackSourcePatches}). */
	@Inject(method = "addCelestialUniforms", at = @At("TAIL"))
	private void outercraft$realSunUniform(UniformHolder uniforms, CallbackInfo ci) {
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.REAL_SUN, () -> IrisSky.star() != null ? 1f : 0f);
		// Up at the camera in view space, for packs whose up OuterCraft rewrote.
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.UP, CelestialUniformsMixin::outercraft$up);
		// The same in the world's axes as the pack is given them, for packs that take heights by those.
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.UP_IN_WORLD, PackAxes::upAtCamera);
		// How far toward space's black the sky is at the camera, for packs whose air's fog OuterCraft thins with it.
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.SPACE, IrisSky::spaceness);
		// The sky's color without that, for the packs' light that is worked out from it.
		uniforms.uniform3d(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.DAY_SKY, IrisSky::daySky);
		// For packs whose light levels OuterCraft spills over edges.
		uniforms.uniformMatrix(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.VIEW_TO_BODY, IrisSky::viewToBody);
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.DAY_PLUS, IrisSky::dayPlus);
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.DAY_MINUS, IrisSky::dayMinus);
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.DAY_HERE, IrisSky::dayHere);
		uniforms.uniform1f(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.DAY_REACH, IrisSky::dayReach);
		uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.BALL_SUN, IrisSky::ballSun);
		// For their cloud programs, which light all clouds alike.
		uniforms.uniform4f(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.CLOUD_SUN, IrisSky::cloudSun);
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.CLOUD_LIGHT, IrisSky::cloudLight);
		uniforms.uniform3f(UniformUpdateFrequency.PER_FRAME, PackSourcePatches.CLOUD_TINT, CloudShellRenderer::nearTint);
	}
}
