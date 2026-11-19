package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import net.minecraft.world.entity.LivingEntity;

import dev.outercraft.physics.BodyGravity;

/** A fall lands as hard as the body's gravity makes it: softer on small moons, harder on big planets. */
@Mixin(LivingEntity.class)
abstract class LivingEntityFallMixin {
	@ModifyVariable(method = "causeFallDamage", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private double outercraft$fallAsHardAsGravity(double fallDistance) {
		LivingEntity self = (LivingEntity) (Object) this;
		return fallDistance * BodyGravity.factorAt(self.level(), self.getX(), self.getZ());
	}
}
