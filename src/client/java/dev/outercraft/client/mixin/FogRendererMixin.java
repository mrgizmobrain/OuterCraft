package dev.outercraft.client.mixin;

import org.joml.Vector3f;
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
import net.minecraft.world.level.material.FogType;

import dev.outercraft.client.nether.NetherFog;
import dev.outercraft.client.render.AtmosphereSky;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.Haze;

/**
 * Fog changes needed once whole planets are drawn in the sky.
 *
 * <p>Put in before other mods' (a lower priority than theirs): Sodium copies the fog's distances at the end of the same method,
 * and by equal priorities it is the order the mods are loaded in that decides whether it copies them before or after they are
 * changed here (it was seen to copy the game's own, 2026-12-23: a ring of sky-colored fog over the last loaded chunks).
 */
@Mixin(value = FogRenderer.class, priority = 900)
abstract class FogRendererMixin {
	/**
	 * The fog color is also what the screen is wiped with before each frame, which shows through below
	 * the horizon. It fades to black on the way up to space along with the sky.
	 */
	@Inject(method = "computeFogColor", at = @At("TAIL"))
	private void outercraft$noHazeInSpace(Camera camera, float partialTicks, ClientLevel level, int renderDistance, float darkenWorldAmount, Vector4f dest, CallbackInfo ci) {
		// The Nether's fog eased from one biome's color to another's, crossing between its layers (Phase 7d).
		NetherFog.ease(level, camera, dest);
		// A desert world's dust storm colors the haze.
		Vector3f fog = new Vector3f(dest.x, dest.y, dest.z);
		Haze.tint(level, camera, fog);
		dest.set(fog.x, fog.y, fog.z, dest.w);
		// The sky's horizon, before the air thins (see AtmosphereSky).
		AtmosphereSky.horizon(fog.x, fog.y, fog.z);
		// Under lava, water or powder snow, its own fog is seen however thin the air is (a star's lava sea, Phase 7d).
		float s = camera.getFluidInCamera() == FogType.NONE ? DistantBodies.spaceness(level, camera) : 0;

		if (s > 0) {
			dest.mul(1 - s, 1 - s, 1 - s, 1);
		}

		// Far-away bodies low in the sky are seen through this haze.
		DistantBodies.setHorizonHaze(dest.x, dest.y, dest.z);
	}

	/**
	 * The game hides the edge of the loaded chunks behind a wall of fog. Here the simplified planet is
	 * drawn beyond that edge, and the fog wall would hide it (and wash out the last loaded chunks in
	 * front of it), so the wall is removed. On a hothouse its thick haze is laid on instead ({@link Haze}).
	 */
	@Inject(method = "setupFog", at = @At("RETURN"))
	private void outercraft$noFogWallInFrontOfThePlanet(Camera camera, int renderDistanceInChunks, DeltaTracker deltaTracker, float darkenWorldAmount, ClientLevel level, CallbackInfoReturnable<FogData> cir) {
		FogData fog = cir.getReturnValue();

		if (DistantBodies.drawsBodyAround(level, camera)) {
			fog.renderDistanceStart = Float.MAX_VALUE;
			fog.renderDistanceEnd = Float.MAX_VALUE;
		}

		// A hothouse's haze, in the open air (under water or lava, or blinded, the nearer fog stays).
		float[] haze = Haze.distances(level, camera);

		if (haze != null && fog.environmentalEnd > haze[1]) {
			fog.environmentalStart = haze[0];
			fog.environmentalEnd = haze[1];
		}

		// Sodium draws no section past where the fog hides everything (see FarGroundRenderer#fogCull).
		FarGroundRenderer.fogCull = Float.isNaN(fog.environmentalEnd) ? fog.renderDistanceEnd : Math.min(fog.renderDistanceEnd, fog.environmentalEnd);
		FarGroundRenderer.fogStart = Float.isNaN(fog.environmentalEnd) || fog.renderDistanceEnd <= fog.environmentalEnd ? fog.renderDistanceStart : fog.environmentalStart;
	}
}
