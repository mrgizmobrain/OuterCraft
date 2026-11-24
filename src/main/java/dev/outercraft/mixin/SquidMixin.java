package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.entity.animal.squid.Squid;

import dev.outercraft.environment.GiantGas;

/** In a gas giant's gas a squid (or glow squid) swims as in water: driven by its tentacles, not falling (see {@link GiantGas}). */
@Mixin(Squid.class)
abstract class SquidMixin {
	@ModifyExpressionValue(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/animal/squid/Squid;isInWater()Z"))
	private boolean outercraft$swimsInGas(boolean water) {
		Squid self = (Squid) (Object) this;
		return water || GiantGas.isIn(self.level(), self.getX(), self.getY(), self.getZ());
	}
}
