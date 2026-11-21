package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

import dev.outercraft.client.view.CameraRoll;
import dev.outercraft.client.view.PlayerOrientation;

/**
 * Applies the player's tilt ({@link PlayerOrientation}) and the edge-crossing {@link CameraRoll} on
 * top of the camera's normal yaw/pitch orientation, and puts the eyes above the feet along the
 * player's own "up" rather than the map's.
 */
@Mixin(Camera.class)
abstract class CameraMixin {
	@Shadow
	@Final
	private Quaternionf rotation;

	@Shadow
	@Final
	private Vector3f forwards;

	@Shadow
	@Final
	private Vector3f up;

	@Shadow
	@Final
	private Vector3f left;

	@Shadow
	private net.minecraft.world.entity.Entity entity;

	@Shadow
	private float eyeHeight;

	@Shadow
	private float eyeHeightOld;

	@Unique
	private final Quaternionf outercraft$extra = new Quaternionf();

	@Unique
	private final Quaternionf outercraft$roll = new Quaternionf();

	@Unique
	private final Vector3f outercraft$eyes = new Vector3f();

	@Inject(method = "setRotation", at = @At("TAIL"))
	private void outercraft$tiltAndRoll(float yRot, float xRot, CallbackInfo ci) {
		boolean changed = PlayerOrientation.view(outercraft$extra);

		if (CameraRoll.current(outercraft$roll)) {
			outercraft$extra.premul(outercraft$roll);
			changed = true;
		}

		if (changed) {
			rotation.premul(outercraft$extra);
			// Same base directions vanilla uses, re-derived from the adjusted rotation.
			forwards.set(0, 0, -1).rotate(rotation);
			up.set(0, 1, 0).rotate(rotation);
			left.set(-1, 0, 0).rotate(rotation);
		}
	}

	@WrapOperation(method = "alignWithEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setPosition(DDD)V"))
	private void outercraft$eyesAlongOwnUp(Camera self, double x, double y, double z, Operation<Void> original, @Local(argsOnly = true) float partialTicks) {
		if (PlayerOrientation.isFree() && entity == Minecraft.getInstance().player) {
			// Turning freely, the eyes turn with the view about the middle of the body (see PlayerOrientation.eyePosition).
			float eye = Mth.lerp(partialTicks, eyeHeightOld, eyeHeight);
			double half = entity.getBbHeight() / 2, out = eye - half;
			original.call(self, x + up.x * out, y - eye + half + up.y * out, z + up.z * out);
		} else if (PlayerOrientation.eyeDirection(outercraft$eyes)) {
			// Vanilla has already added the eye height straight up the map; move it to where the eyes really are.
			float eye = Mth.lerp(partialTicks, eyeHeightOld, eyeHeight);
			original.call(self, x + outercraft$eyes.x * eye, y - eye + outercraft$eyes.y * eye, z + outercraft$eyes.z * eye);
		} else {
			original.call(self, x, y, z);
		}
	}
}
