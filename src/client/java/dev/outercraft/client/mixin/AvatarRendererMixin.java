package dev.outercraft.client.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Quaternionf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.player.AvatarRenderer;
import net.minecraft.client.renderer.entity.state.AvatarRenderState;

import dev.outercraft.client.view.PlayerTilts;

/**
 * A player's model is turned by their tilt (see {@link PlayerTilts}) about its middle, before the game
 * turns it to face where they are facing: so someone floating in space, or easing back upright on the
 * way down, is seen turned as they see the world; the player's own model in third person too.
 */
@Mixin(AvatarRenderer.class)
abstract class AvatarRendererMixin {
	@Inject(method = "setupRotations(Lnet/minecraft/client/renderer/entity/state/AvatarRenderState;Lcom/mojang/blaze3d/vertex/PoseStack;FF)V", at = @At("HEAD"))
	private void outercraft$tilted(AvatarRenderState state, PoseStack poseStack, float bodyRot, float scale, CallbackInfo ci) {
		Quaternionf tilt = PlayerTilts.of(state.id, Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true));

		if (tilt != null) {
			poseStack.rotateAround(tilt, 0, state.boundingBoxHeight / 2 / Math.max(scale, 1e-3f), 0);
		}
	}
}
