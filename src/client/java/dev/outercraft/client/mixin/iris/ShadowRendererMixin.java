package dev.outercraft.client.mixin.iris;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;

import net.irisshaders.iris.shadows.ShadowRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;

import dev.outercraft.client.compat.iris.DrawnShadows;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.ForeignFaceRenderer;
import dev.outercraft.client.render.seam.FoldedBlockEntities;
import dev.outercraft.client.round.RoundThings;

/**
 * What OuterCraft draws itself, in a pack's shadow map too: the far ground's water, with the game's own (after Iris has kept a copy of what is
 * solid), and creatures, chests and the like over an edge. And all of them where they are drawn, on a planet drawn as a ball.
 */
@Mixin(value = ShadowRenderer.class, remap = false)
abstract class ShadowRendererMixin {
	@Shadow
	@Final
	private boolean shouldRenderTranslucent;

	@Shadow
	@Final
	private boolean shouldRenderEntities;

	@Shadow
	@Final
	private boolean shouldRenderBlockEntities;

	@Shadow
	@Final
	private LevelRenderState levelRenderState;

	@Shadow
	@Final
	private SubmitNodeStorage submitNodeStorage;

	@Inject(method = "renderShadowPass", at = @At(value = "INVOKE",
			target = "Lnet/irisshaders/iris/shadows/ShadowRenderer;copyPreTranslucentDepth(Lnet/irisshaders/iris/mixin/LevelRendererAccessor;)V", shift = At.Shift.AFTER))
	private void outercraft$farWater(CallbackInfo ci) {
		if (shouldRenderTranslucent) {
			FarGroundRenderer.drawShadowWater();
		}
	}

	@ModifyVariable(method = "extractVisibleEntities", at = @At("HEAD"), argsOnly = true)
	private Frustum outercraft$byWhereTheyAreDrawn(Frustum usual) {
		return RoundThings.here() == null ? usual : new DrawnShadows(usual);
	}

	@WrapOperation(method = "renderEntities", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lnet/minecraft/client/renderer/state/level/CameraRenderState;DDDLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V"))
	private void outercraft$creaturesOnTheBall(EntityRenderDispatcher dispatcher, EntityRenderState state, CameraRenderState camera, double x, double y, double z,
			PoseStack poseStack, SubmitNodeCollector output, Operation<Void> original) {
		RoundThings.creature(camera, poseStack, x, y, z, (atX, atY, atZ) -> original.call(dispatcher, state, camera, atX, atY, atZ, poseStack, output));
	}

	@Inject(method = "renderEntities", at = @At("TAIL"))
	private void outercraft$creaturesOverAnEdge(CallbackInfoReturnable<Integer> cir, @Local(argsOnly = true) PoseStack poseStack, @Local(argsOnly = true) Frustum casts) {
		if (shouldRenderEntities) {
			ForeignFaceRenderer.submitShadows(poseStack, levelRenderState.cameraRenderState, submitNodeStorage, casts);
		}
	}

	@WrapOperation(method = "renderBlockEntities", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V"))
	private void outercraft$chestsOnTheBall(PoseStack poseStack, double x, double y, double z, Operation<Void> original) {
		if (!RoundThings.block(poseStack, levelRenderState.cameraRenderState.pos, x, y, z)) {
			original.call(poseStack, x, y, z);
		}
	}

	@Inject(method = "renderBlockEntities", at = @At("TAIL"))
	private void outercraft$chestsOverAnEdge(CallbackInfoReturnable<Integer> cir, @Local(argsOnly = true) PoseStack poseStack) {
		FoldedBlockEntities.submitShadows(poseStack, levelRenderState, submitNodeStorage, !shouldRenderBlockEntities);
	}
}
