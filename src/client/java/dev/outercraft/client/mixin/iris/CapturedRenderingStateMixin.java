package dev.outercraft.client.mixin.iris;

import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.Minecraft;
import net.minecraft.world.attribute.EnvironmentAttributes;

import dev.outercraft.client.compat.iris.PackAxes;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.EclipseLight;

/** The fog's color a pack is given fades to black on the way out to space, and is the open day's still in an eclipse, as the sky's (see {@code CommonUniformsMixin}). */
@Mixin(value = CapturedRenderingState.class, remap = false)
abstract class CapturedRenderingStateMixin {
	/** Iris takes the frame's view as it begins one, before anything is worked out from it. */
	@Inject(method = "setGbufferModelView", at = @At("TAIL"))
	private void outercraft$newFrame(Matrix4fc view, CallbackInfo ci) {
		PackAxes.newFrame();
	}

	@Inject(method = "getFogColor", at = @At("RETURN"), cancellable = true)
	private void outercraft$blackInSpace(CallbackInfoReturnable<Vector3d> cir) {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.level == null) {
			return;
		}

		cir.setReturnValue(new Vector3d(cir.getReturnValue()).add(new Vector3d(EclipseLight.taken(EnvironmentAttributes.FOG_COLOR))));
		float s = DistantBodies.spaceness(minecraft.level, minecraft.gameRenderer.mainCamera());

		if (s > 0) {
			cir.setReturnValue(new Vector3d(cir.getReturnValue()).mul(1 - s));
		}
	}
}
