package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.round.RoundWalk;
import dev.outercraft.client.view.TiltedFlight;
import dev.outercraft.interact.RoundAim;
import dev.outercraft.interact.SeamInteraction;

/**
 * Lets the crosshair land on blocks of a neighboring planet face, and on what is drawn under it where the planet is drawn as a ball;
 * turns flight's up and down to the player's own up.
 */
@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin {
	/** Jump and sneak while flying push along the player's own up when they are tilted (see {@link TiltedFlight}). */
	@WrapOperation(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;add(DDD)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 outercraft$flyUpTheWayYouFace(Vec3 movement, double x, double y, double z, Operation<Vec3> original) {
		Vec3 push = TiltedFlight.verticalPush((LocalPlayer) (Object) this, x, y, z);
		return original.call(movement, push.x, push.y, push.z);
	}

	/** Flight ends as one's own feet come down on something, whichever way up they are (see {@link TiltedFlight#standing}). */
	@ModifyExpressionValue(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;onGround()Z"))
	private boolean outercraft$landOnOwnFeet(boolean onGround) {
		return TiltedFlight.standing((LocalPlayer) (Object) this, onGround);
	}

	@ModifyReturnValue(method = "raycastHitResult", at = @At("RETURN"))
	private HitResult outercraft$pickAcrossFaces(HitResult original, float partialTicks, Entity cameraEntity) {
		LocalPlayer self = (LocalPlayer) (Object) this;
		Vec3 from = cameraEntity.getEyePosition(partialTicks);
		RoundAim aim = RoundWalk.aim(self, cameraEntity, partialTicks);

		if (aim != null) {
			return aim.pick(self.blockInteractionRange(), self.entityInteractionRange(), self.getActiveItem().get(DataComponents.ATTACK_RANGE));
		}

		double range = self.blockInteractionRange();
		double nearest = original.getType() == HitResult.Type.MISS ? range * range : original.getLocation().distanceToSqr(from);
		return SeamInteraction.pick(self, from, cameraEntity.getViewVector(partialTicks), range, original, nearest);
	}
}
