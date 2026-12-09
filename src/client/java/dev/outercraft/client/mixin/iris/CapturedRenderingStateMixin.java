package dev.outercraft.client.mixin.iris;

import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.minecraft.client.Minecraft;

import dev.outercraft.client.render.DistantBodies;

/** The fog's color a pack is given fades to black on the way out to space, as the sky's does (see {@code CommonUniformsMixin}). */
@Mixin(value = CapturedRenderingState.class, remap = false)
abstract class CapturedRenderingStateMixin {
	@Inject(method = "getFogColor", at = @At("RETURN"), cancellable = true)
	private void outercraft$blackInSpace(CallbackInfoReturnable<Vector3d> cir) {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.level == null) {
			return;
		}

		float s = DistantBodies.spaceness(minecraft.level, minecraft.gameRenderer.mainCamera());

		if (s > 0) {
			cir.setReturnValue(new Vector3d(cir.getReturnValue()).mul(1 - s));
		}
	}
}
