package dev.outercraft.client.mixin;

import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;

import dev.outercraft.client.render.DistantBodies;

/** Fog changes needed once whole planets are drawn in the sky. */
@Mixin(FogRenderer.class)
abstract class FogRendererMixin {
	/**
	 * The fog colour is also what the screen is wiped with before each frame, which shows through below
	 * the horizon. It fades to black on the way up to space along with the sky.
	 */
	@Inject(method = "computeFogColor", at = @At("TAIL"))
	private void outercraft$noHazeInSpace(Camera camera, float partialTicks, ClientLevel level, int renderDistance, float darkenWorldAmount, Vector4f dest, CallbackInfo ci) {
		float s = DistantBodies.spaceness(level, camera);

		if (s > 0) {
			dest.mul(1 - s, 1 - s, 1 - s, 1);
		}

		// Far-away bodies low in the sky are seen through this haze.
		DistantBodies.setHorizonHaze(dest.x, dest.y, dest.z);
	}

	/**
	 * The game hides the edge of the loaded chunks behind a wall of fog. Here the simplified planet is
	 * drawn beyond that edge, and the fog wall would hide it (and wash out the last loaded chunks in
	 * front of it), so the wall is removed.
	 */
	@Inject(method = "setupFog", at = @At("RETURN"))
	private void outercraft$noFogWallInFrontOfThePlanet(Camera camera, int renderDistanceInChunks, DeltaTracker deltaTracker, float darkenWorldAmount, ClientLevel level, CallbackInfoReturnable<FogData> cir) {
		if (DistantBodies.drawsBodyAround(level, camera)) {
			FogData fog = cir.getReturnValue();
			fog.renderDistanceStart = Float.MAX_VALUE;
			fog.renderDistanceEnd = Float.MAX_VALUE;
		}
	}
}
