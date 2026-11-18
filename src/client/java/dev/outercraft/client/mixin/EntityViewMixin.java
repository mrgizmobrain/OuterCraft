package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.view.PlayerOrientation;

/**
 * The direction the local player is looking in, wherever the game asks for it (rocket thrust, what
 * the crosshair is on), takes their tilt into account, so it always matches what the camera shows.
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
}
