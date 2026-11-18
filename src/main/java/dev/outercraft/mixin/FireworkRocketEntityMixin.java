package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.FireworkRocketEntity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.physics.SpacePhysics;

/** Turns a firework rocket's push on an elytra flier into plain thrust once they are out of the atmosphere. */
@Mixin(FireworkRocketEntity.class)
abstract class FireworkRocketEntityMixin {
	@WrapOperation(
			method = "tick",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V"))
	private void outercraft$thrustInSpace(LivingEntity flier, Vec3 vanillaResult, Operation<Void> original) {
		original.call(flier, SpacePhysics.rocketBoost(flier, vanillaResult));
	}
}
