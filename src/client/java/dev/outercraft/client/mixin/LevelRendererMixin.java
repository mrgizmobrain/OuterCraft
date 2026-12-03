package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSeams;
import dev.outercraft.client.render.seam.SeamMeshing;
import dev.outercraft.universe.Seams;

/** Seam fixes in the game's world renderer, and where planets' clouds go in. */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	/**
	 * Draws the black selection outline where the block physically is when the crosshair is on a
	 * block of a neighboring planet face, instead of thousands of blocks away in that face's own map.
	 */
	@WrapOperation(
			method = "submitBlockOutline",
			at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V"))
	private void outercraft$outlineAcrossFaces(PoseStack poseStack, double x, double y, double z, Operation<Void> original, @Local(argsOnly = true) LevelRenderState state) {
		BlockPos pos = state.blockOutlineRenderState.pos();
		Seams.Pair pair = ClientSeams.toPlayer(pos.getX(), pos.getZ());

		if (pair == null) {
			original.call(poseStack, x, y, z);
			return;
		}

		// The block's corner, moved into the player's map; the shape is then turned about that corner.
		Vec3 corner = pair.map(Vec3.atLowerCornerOf(pos));
		Vec3 camera = state.cameraRenderState.pos;
		float[] m = pair.rotation().toColumnMajor3x3();
		original.call(poseStack, corner.x - camera.x, corner.y - camera.y, corner.z - camera.z);
		poseStack.mulPose(new Matrix4f(m[0], m[1], m[2], 0, m[3], m[4], m[5], 0, m[6], m[7], m[8], 0, 0, 0, 0, 1));
	}

	/**
	 * Crossing an edge moves the camera thousands of blocks, to the next face's map, which the game
	 * has not built yet. For a moment afterwards, the sections right around the player are built at
	 * once instead of in the background, so there is no gap in the ground underfoot: as many as fit in
	 * {@link #BUILD_AT_ONCE_PER_FRAME} each frame, nearest first (the game goes through them in the order it
	 * sees them from the camera), the rest in the background. Building all of them at once (about 70)
	 * dropped frames at every crossing.
	 */
	@WrapOperation(
			method = "compileSections",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/SectionRenderDispatcher$RenderSection;compileAsync(Lnet/minecraft/client/renderer/chunk/RenderSectionRegion;)V"))
	private void outercraft$buildNearbyAtOnceAfterCrossing(SectionRenderDispatcher.RenderSection section, RenderSectionRegion region, Operation<Void> original,
			@Local(ordinal = 0) double distanceSquared) {
		if (distanceSquared < NEARBY_AFTER_CROSSING * NEARBY_AFTER_CROSSING && SeamMeshing.justCrossed() && outercraft$builtThisFrame < BUILD_AT_ONCE_PER_FRAME) {
			long start = System.nanoTime();
			section.compileSync(region);
			long took = System.nanoTime() - start;
			outercraft$builtThisFrame += took;
			SeamMeshing.buildAtOnceNanos.addAndGet(took);
			SeamMeshing.builtAtOnce.incrementAndGet();
			SeamMeshing.slowestBuildFrameNanos.accumulateAndGet(outercraft$builtThisFrame, Math::max);
		} else {
			original.call(section, region);
		}
	}

	/** How long building sections at once after a crossing may take in one frame, nanoseconds. */
	@Unique
	private static final long BUILD_AT_ONCE_PER_FRAME = 6_000_000L;
	/** How long it has taken in this frame so far. */
	@Unique
	private static long outercraft$builtThisFrame;

	@Inject(method = "compileSections", at = @At("HEAD"))
	private void outercraft$newFrame(CallbackInfo ci) {
		outercraft$builtThisFrame = 0;
	}

	@Shadow
	@Final
	private LevelRenderState levelRenderState;

	/** Planets' clouds go in before what is drawn on top of everything, which clears the depth (see {@link dev.outercraft.client.render.CloudShellRenderer#renderNearBeforeOnTop}). */
	@Inject(method = "executeAlwaysOnTop", at = @At("HEAD"))
	private void outercraft$cloudsBeforeOnTop(CallbackInfo ci) {
		dev.outercraft.client.render.CloudShellRenderer.renderNearBeforeOnTop(levelRenderState.cameraRenderState.pos);
	}

	/** How close (in blocks, from a section's center) "right around the player" is. */
	@Unique
	private static final double NEARBY_AFTER_CROSSING = 28;
}
