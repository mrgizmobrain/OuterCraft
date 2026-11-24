package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.entity.animal.AgeableWaterCreature;

import dev.outercraft.environment.GiantGas;

/** Squid and their kind run out of air out of water, but not in a gas giant's gas, where they swim (see {@link GiantGas}). */
@Mixin(AgeableWaterCreature.class)
abstract class AgeableWaterCreatureMixin {
	@ModifyExpressionValue(method = "handleAirSupply", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/animal/AgeableWaterCreature;isInWater()Z"))
	private boolean outercraft$breathesTheGas(boolean water) {
		AgeableWaterCreature self = (AgeableWaterCreature) (Object) this;
		return water || GiantGas.isIn(self.level(), self.getX(), self.getY(), self.getZ());
	}
}
