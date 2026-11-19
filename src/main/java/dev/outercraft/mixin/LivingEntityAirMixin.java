package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.entity.LivingEntity;

import dev.outercraft.environment.LocalAir;

/**
 * In space and on airless moons, breathing works as it does with your head underwater: the air bar
 * runs down (slower with Respiration, not at all with Water Breathing or Conduit Power), and when it
 * is empty you take damage.
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityAirMixin {
	@ModifyExpressionValue(method = "baseTick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/LivingEntity;isEyeInFluid(Lnet/minecraft/tags/TagKey;)Z", ordinal = 0))
	private boolean outercraft$noAirToBreathe(boolean underwater) {
		return underwater || LocalAir.isAirless((LivingEntity) (Object) this);
	}

	@WrapOperation(method = "baseTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/damagesource/DamageSources;drown()Lnet/minecraft/world/damagesource/DamageSource;"))
	private DamageSource outercraft$outOfAirNotDrowned(DamageSources sources, Operation<DamageSource> original) {
		LivingEntity self = (LivingEntity) (Object) this;
		return LocalAir.isAirless(self) && !self.isInWater() ? LocalAir.noAir(self.level()) : original.call(sources);
	}
}
