package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.view.PlayerOrientation;

/**
 * The direction the local player is looking in, wherever the game asks for it (rocket thrust, what
 * the crosshair is on), takes their tilt into account, so it always matches what the camera shows;
 * so does their own up. While weightless the mouse turns their view freely (see
 * {@link PlayerOrientation#turnFree}), and the crosshair's ray starts where the camera is.
 */
@Mixin(Entity.class)
abstract class EntityViewMixin {
	@ModifyReturnValue(method = "getViewVector", at = @At("RETURN"))
	private Vec3 outercraft$tiltedView(Vec3 original, float partialTicks) {
		return PlayerOrientation.orient((Entity) (Object) this, original, partialTicks);
	}

	@ModifyReturnValue(method = "getLookAngle", at = @At("RETURN"))
	private Vec3 outercraft$tiltedLook(Vec3 original) {
		return PlayerOrientation.orient((Entity) (Object) this, original, 1);
	}

	@ModifyReturnValue(method = "getUpVector", at = @At("RETURN"))
	private Vec3 outercraft$tiltedUp(Vec3 original, float partialTicks) {
		return PlayerOrientation.orient((Entity) (Object) this, original, partialTicks);
	}

	@ModifyReturnValue(method = "getEyePosition(F)Lnet/minecraft/world/phys/Vec3;", at = @At("RETURN"))
	private Vec3 outercraft$freeEyes(Vec3 original, float partialTicks) {
		return PlayerOrientation.eyePosition((Entity) (Object) this, original, partialTicks);
	}

	@ModifyReturnValue(method = "getEyePosition()Lnet/minecraft/world/phys/Vec3;", at = @At("RETURN"))
	private Vec3 outercraft$freeEyesNow(Vec3 original) {
		return PlayerOrientation.eyePosition((Entity) (Object) this, original, 1);
	}

	@Inject(method = "turn", at = @At("HEAD"), cancellable = true)
	private void outercraft$turnFreely(double xo, double yo, CallbackInfo ci) {
		if (PlayerOrientation.turnFree((Entity) (Object) this, xo, yo)) {
			ci.cancel();
		}
	}
}
