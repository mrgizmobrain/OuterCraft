package dev.outercraft.client.mixin;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.world.level.dimension.DimensionType;

import dev.outercraft.client.debug.ClientCosts;
import dev.outercraft.client.render.ClientSky;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.GalaxyGlows;
import dev.outercraft.client.render.PackTargets;
import dev.outercraft.debug.Costs;
import dev.outercraft.universe.UniverseDimension;

/**
 * Adds far-away bodies to the sky, fades the sky to black with stars on the way up to space, keeps
 * the stars fixed in space (so they wheel overhead as the body turns), and turns the sunrise glow toward the real star.
 */
@Mixin(SkyRenderer.class)
abstract class SkyRendererMixin {
	@Shadow
	@Final
	private RenderTarget renderTarget;

	/** The time spent drawing the sky's bodies, the far ground and the rest of space (see Costs). */
	@Unique
	private static final Costs.Meter SKY = ClientCosts.meter("frame sky and far ground");

	/**
	 * The game's own sun and moon are left out of the universe's sky: the real star and moons are drawn, where they really are. (They used to be drawn wholly
	 * clear; Photon 1.1 draws what its program for them is given in full all the same: a yellow square and a moon, seen on 2026-12-24.)
	 */
	@Inject(method = {"renderSun", "renderMoon"}, at = @At("HEAD"), cancellable = true)
	private void outercraft$notTheGamesOwn(CallbackInfo ci) {
		if (UniverseDimension.is(Minecraft.getInstance().level)) {
			ci.cancel();
		}
	}

	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void outercraft$skyOfSpace(ClientLevel level, float partialTicks, Camera camera, SkyRenderState state, CallbackInfo ci) {
		DistantBodies.adjustSky(level, camera, state);
	}

	@Inject(method = "render", at = @At("TAIL"))
	private void outercraft$drawBodies(GpuBufferSlice skyFog, SkyRenderState state, CallbackInfo ci) {
		long start = SKY.start();
		DistantBodies.render(PackTargets.sky.apply(renderTarget));
		SKY.stop(start);
	}

	/** Other galaxies' glows in home's End (Phase 7f), after its sky (which returns early). */
	@Inject(method = "render", at = @At("RETURN"))
	private void outercraft$drawGalaxies(GpuBufferSlice skyFog, SkyRenderState state, CallbackInfo ci) {
		if (state.skybox == DimensionType.Skybox.END) {
			GalaxyGlows.render(PackTargets.sky.apply(renderTarget));
		}
	}

	@WrapOperation(method = "renderSunMoonAndStars", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/SkyRenderer;renderStars(Lcom/mojang/renderpearl/api/commands/RenderPass;FLcom/mojang/blaze3d/vertex/PoseStack;)V"))
	private void outercraft$starsStayPut(SkyRenderer self, RenderPass pass, float brightness, PoseStack pose, Operation<Void> original) {
		Matrix4f fixed = ClientSky.starRotation();

		if (fixed == null) {
			original.call(self, pass, brightness, pose);
			return;
		}

		PoseStack stars = new PoseStack();
		stars.mulPose(fixed);
		original.call(self, pass, brightness, stars);
	}

	/** The game draws the glow due east at sunrise and due west at sunset; here it goes under the real star. */
	@WrapOperation(method = "render", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/SkyRenderer;renderSunriseAndSunset(Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/blaze3d/vertex/PoseStack;FLorg/joml/Vector4fc;)V"))
	private void outercraft$glowUnderTheStar(SkyRenderer self, RenderPass pass, PoseStack pose, float sunAngle, Vector4fc color, Operation<Void> original) {
		Vector3f star = ClientSky.starDirection();

		if (star == null) {
			original.call(self, pass, pose, sunAngle, color);
			return;
		}

		if (Math.hypot(star.x, star.z) < 1e-4) {
			return;
		}

		// With a sun angle whose sine is positive, the game's glow faces -x; turn -x toward the star.
		PoseStack glow = new PoseStack();
		glow.rotate(Axis.YP, (float) Math.atan2(star.z, -star.x));
		original.call(self, pass, glow, (float) (Math.PI / 2), color);
	}
}
