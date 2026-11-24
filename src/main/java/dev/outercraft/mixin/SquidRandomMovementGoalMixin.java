package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.entity.animal.squid.Squid;

import dev.outercraft.environment.GiantGas;

/**
 * A squid picks a new way to swim now and then, but every tick while out of water; in a gas giant's
 * gas it keeps a way for a while, as in water (see {@link GiantGas}).
 */
@Mixin(targets = "net.minecraft.world.entity.animal.squid.Squid$SquidRandomMovementGoal")
abstract class SquidRandomMovementGoalMixin {
	@Shadow
	@Final
	private Squid squid;

	// The goal reads the squid's wasTouchingWater through the accessor the compiler made for it.
	@ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/animal/squid/Squid;access$000(Lnet/minecraft/world/entity/animal/squid/Squid;)Z"))
	private boolean outercraft$keepsItsWayInGas(boolean water) {
		return water || GiantGas.isIn(squid.level(), squid.getX(), squid.getY(), squid.getZ());
	}
}
