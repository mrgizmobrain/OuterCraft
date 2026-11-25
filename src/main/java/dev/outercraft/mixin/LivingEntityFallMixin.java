package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.world.entity.LivingEntity;

import dev.outercraft.physics.BodyGravity;

/**
 * A fall lands as hard as the body's gravity makes it: softer on small moons, harder on big planets.
 * And on the heaviest planets legs are strong enough to jump up a block.
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityFallMixin {
	@ModifyVariable(method = "causeFallDamage", at = @At("HEAD"), argsOnly = true, ordinal = 0)
	private double outercraft$fallAsHardAsGravity(double fallDistance) {
		LivingEntity self = (LivingEntity) (Object) this;
		return fallDistance * BodyGravity.factorAt(self.level(), self.getX(), self.getY(), self.getZ());
	}

	@Inject(method = "getJumpPower(F)F", at = @At("RETURN"), cancellable = true)
	private void outercraft$jumpABlockOnHeavyPlanets(float multiplier, CallbackInfoReturnable<Float> cir) {
		LivingEntity self = (LivingEntity) (Object) this;
		double factor = BodyGravity.factorAt(self.level(), self.getX(), self.getY(), self.getZ());

		// Weightless there is no ground to jump from: pushing off something is done another way (Weightless).
		if (factor == 0) {
			cir.setReturnValue(0F);
			return;
		}

		double boost = BodyGravity.jumpBoost(factor);

		if (boost != 1) {
			cir.setReturnValue((float) (cir.getReturnValueF() * boost));
		}
	}
}
