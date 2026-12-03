package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;

import dev.outercraft.client.view.PlayerOrientation;

/**
 * While the local player's view is held as it was over a cube edge ({@link PlayerOrientation#walkingYaw}),
 * the movement keys go the way the view faces along the ground, not by the yaw it is measured with.
 */
@Mixin(Entity.class)
abstract class EntityWalkMixin {
	@WrapOperation(method = "moveRelative", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;getYRot()F"))
	private float outercraft$walkTheWayTheViewFaces(Entity self, Operation<Float> original) {
		return self instanceof LocalPlayer player ? PlayerOrientation.walkingYaw(player) : original.call(self);
	}
}
