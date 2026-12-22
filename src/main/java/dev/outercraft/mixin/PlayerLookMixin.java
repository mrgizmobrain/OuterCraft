package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.players.Tilts;

/**
 * On the server, where a tilted player looks (and their own up) takes their tilt into account, as their client does
 * (see the client's {@code EntityViewMixin}): what asks for it (a crossbow's bolts, an eye of ender) goes where they
 * see themselves looking. Projectiles and dropped items, which the game aims by yaw and pitch alone, are turned in
 * {@link ProjectileMixin} and {@link LivingEntityDropMixin}.
 */
@Mixin(Entity.class)
abstract class PlayerLookMixin {
	@ModifyReturnValue(method = "getViewVector", at = @At("RETURN"))
	private Vec3 outercraft$tiltedView(Vec3 original) {
		return Tilts.turn((Entity) (Object) this, original);
	}

	@ModifyReturnValue(method = "getLookAngle", at = @At("RETURN"))
	private Vec3 outercraft$tiltedLook(Vec3 original) {
		return Tilts.turn((Entity) (Object) this, original);
	}

	@ModifyReturnValue(method = "getUpVector", at = @At("RETURN"))
	private Vec3 outercraft$tiltedUp(Vec3 original) {
		return Tilts.turn((Entity) (Object) this, original);
	}
}
