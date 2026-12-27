package dev.outercraft.client.mixin;

import java.util.Objects;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.render.CloudShellRenderer;
import dev.outercraft.client.render.seam.FoldedBlockEntities;
import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.client.render.seam.MovedCracks;
import dev.outercraft.client.render.seam.SeamMeshing;
import dev.outercraft.client.round.RoundThings;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.universe.UniverseDimension;

/**
 * When a section needs rebuilding (a block, its light, or a whole chunk arrived), the sections in the
 * other faces' maps that show it, built into their own terrain, are rebuilt too. With Sodium, the game's
 * marking hands each section on to Sodium's, which passes it on itself (SodiumWorldRendererMixin): passed on
 * here too, each section was handed on to its views twice over, and each of those again, 36 rebuilds for one
 * (found on 2026-12-20: a chunk's light arriving marks 468 sections, which took up to 40 ms).
 */
@Mixin(LevelExtractor.class)
abstract class LevelExtractorMixin {
	@Unique
	private boolean outercraft$passingOn;

	@Shadow
	private void setSectionDirty(int sectionX, int sectionY, int sectionZ, boolean playerChanged) {
		throw new AssertionError();
	}

	@Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"))
	private void outercraft$alsoWhereItIsSeen(int sectionX, int sectionY, int sectionZ, boolean playerChanged, CallbackInfo ci) {
		// The game only knows its own sections, round the camera; the folded faces' are built by them.
		FoldedFaces.markDirty(sectionX, sectionY, sectionZ, playerChanged);

		if (outercraft$passingOn || FoldedFaces.SODIUM) {
			return;
		}

		long[] views = SeamMeshing.loadedViewsOf(sectionX, sectionY, sectionZ);

		if (views.length == 0) {
			return;
		}

		outercraft$passingOn = true;

		try {
			for (long node : views) {
				setSectionDirty(SectionPos.x(node), SectionPos.y(node), SectionPos.z(node), playerChanged);
			}
		} finally {
			outercraft$passingOn = false;
		}
	}

	@Unique
	private @Nullable Vector3d outercraft$seenFrom;

	@Unique
	private int outercraft$seenAt;

	/**
	 * What is in view is gathered anew whenever the camera has moved over a planet drawn as a ball, and when it comes to be drawn so or
	 * not any more. (Usually the game does so as the camera turns, and goes by a wider view for as long as it only moves a little.)
	 */
	@ModifyExpressionValue(method = "extract", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SectionOcclusionGraph;consumeFrustumUpdate()Z"))
	private boolean outercraft$sectionsOnTheBall(boolean update) {
		RoundView round = RoundThings.here();
		Vector3d from = round == null ? null : new Vector3d(round.eyeOnBall());
		boolean same = Objects.equals(from, outercraft$seenFrom) && outercraft$seenAt == RoundView.changes();
		outercraft$seenFrom = from;
		outercraft$seenAt = RoundView.changes();
		return update || !same;
	}

	/** A block being dug over an edge is as far off as it is seen (see {@link MovedCracks}). */
	@WrapOperation(method = "extractBlockDestroyAnimation", at = @At(value = "INVOKE", target = "Lnet/minecraft/core/BlockPos;distToCenterSqr(DDD)D"))
	private double outercraft$cracksAcrossFaces(BlockPos pos, double x, double y, double z, Operation<Double> original) {
		return UniverseDimension.is(Minecraft.getInstance().level) ? MovedCracks.distanceSqr(pos, new Vec3(x, y, z)) : original.call(pos, x, y, z);
	}

	/** What block entities the folded faces show is gathered anew each frame. */
	@Inject(method = "extract", at = @At("HEAD"))
	private void outercraft$beginFoldedBlockEntities(CallbackInfo ci) {
		FoldedBlockEntities.begin();
	}

	/** After the game gathers the block entities of its sections, those of the folded faces (with Sodium, see SodiumWorldRendererMixin). */
	@Inject(method = "extractVisibleBlockEntities", at = @At("TAIL"))
	private void outercraft$foldedBlockEntities(Camera camera, float partialTicks, LevelRenderState state,
			CallbackInfo ci) {
		FoldedFaces.extractBlockEntities(camera.position(), partialTicks);
	}

	/** Another level, or none: the folded faces forget what they held. */
	@Inject(method = "setLevel", at = @At("HEAD"))
	private void outercraft$forgetFoldedFaces(CallbackInfo ci) {
		FoldedFaces.clear();
	}

	/**
	 * In the universe the game's own flat cloud layer is left out (with no color it is not drawn):
	 * planets' cloud shells are drawn instead (see {@link CloudShellRenderer}), in the color the game
	 * would have given its clouds this frame, by day, night, eclipse and weather where the camera is.
	 */
	@ModifyExpressionValue(method = "extract", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/ARGB;colorFromVector4f(Lorg/joml/Vector4fc;)I"))
	private int outercraft$noFlatClouds(int color) {
		ClientLevel level = Minecraft.getInstance().level;

		if (level != null && UniverseDimension.is(level)) {
			CloudShellRenderer.frameColor = color;
			return 0;
		}

		return color;
	}
}
