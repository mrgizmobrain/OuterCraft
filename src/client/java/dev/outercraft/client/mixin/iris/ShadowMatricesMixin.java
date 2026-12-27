package dev.outercraft.client.mixin.iris;

import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.mojang.blaze3d.vertex.PoseStack;

import net.irisshaders.iris.shadows.ShadowMatrices;
import net.irisshaders.iris.uniforms.CelestialUniforms;

import dev.outercraft.client.compat.iris.IrisShadows;
import dev.outercraft.client.compat.iris.IrisSky;

/** Shadows cast away from where the star really is (Iris points its shadow camera along the game's own sun path). */
@Mixin(value = ShadowMatrices.class, remap = false)
abstract class ShadowMatricesMixin {
	@Inject(method = "createBaselineModelViewMatrix", at = @At("TAIL"))
	private static void outercraft$realStar(PoseStack target, float shadowAngle, float sunPathRotation, float a, float b, CallbackInfo ci) {
		Vector3f star = IrisSky.star();

		if (star == null) {
			return;
		}

		// The baseline is only a turn; the star always lights from above the horizon it is drawn at,
		// and at night the moon (opposite) does, as the game's own shadows switch to it.
		if (!CelestialUniforms.isDay()) {
			star.negate();
		}

		Matrix4f turn = IrisSky.shadowTurn(star);
		target.last().pose().set(turn);
		target.last().normal().set(turn.get3x3(new Matrix3f()));
	}

	/** Shadows stay where they are on a planet drawn as a ball as it turns under who walks on it. */
	@Inject(method = "snapModelViewToGrid", at = @At("HEAD"), cancellable = true)
	private static void outercraft$stayOnTheBall(PoseStack target, float interval, double cameraX, double cameraY, double cameraZ, CallbackInfo ci) {
		Vector3f moved = IrisShadows.snapped(interval);

		if (moved != null) {
			target.last().pose().translate(moved);
			ci.cancel();
		}
	}
}
