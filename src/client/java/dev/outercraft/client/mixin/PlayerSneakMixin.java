package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

import dev.outercraft.client.round.RoundWalk;

/** Sneaking stops at a drop, but not at the edge of a planet drawn as a ball, over which the ground goes on. */
@Mixin(Player.class)
abstract class PlayerSneakMixin {
	@WrapOperation(method = "canFallAtLeast", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;noCollision(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Z"))
	private boolean outercraft$groundOverTheEdge(Level level, Entity self, AABB below, Operation<Boolean> original) {
		return RoundWalk.isMoving(self) ? RoundWalk.isFree(self, below) : original.call(level, self, below);
	}
}
