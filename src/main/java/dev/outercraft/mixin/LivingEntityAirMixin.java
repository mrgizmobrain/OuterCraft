package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageSources;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.ThinAir;

/**
 * Where the air cannot be breathed (space, airless worlds, toxic air or gas: see {@link LocalAir}),
 * breathing works as it does with your head underwater: the air bar runs down (slower with
 * Respiration, not at all with Water Breathing or Conduit Power), and
 * when it is empty you take damage, with no drowning bubbles. In thin air a player's runs down
 * the same way, only more slowly, by how hard they work ({@link ThinAir}).
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityAirMixin {
	@ModifyExpressionValue(method = "baseTick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/entity/LivingEntity;isEyeInFluid(Lnet/minecraft/tags/TagKey;)Z", ordinal = 0))
	private boolean outercraft$noAirToBreathe(boolean underwater) {
		return underwater || LocalAir.cannotBreathe((LivingEntity) (Object) this);
	}

	@WrapOperation(method = "baseTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/damagesource/DamageSources;drown()Lnet/minecraft/world/damagesource/DamageSource;"))
	private DamageSource outercraft$outOfAirNotDrowned(DamageSources sources, Operation<DamageSource> original) {
		LivingEntity self = (LivingEntity) (Object) this;
		return LocalAir.cannotBreathe(self) && !self.isInWater() ? LocalAir.noAir(self.level()) : original.call(sources);
	}

	/** Out of air there is no water to breathe bubbles out into: the drowning bubbles (entity event 67) are left out. */
	@WrapOperation(method = "baseTick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;broadcastEntityEvent(Lnet/minecraft/world/entity/Entity;B)V"))
	private void outercraft$noBubblesWithoutWater(ServerLevel level, Entity entity, byte event, Operation<Void> original) {
		LivingEntity self = (LivingEntity) (Object) this;

		if (event != DROWNING_BUBBLES || !LocalAir.cannotBreathe(self) || self.isInWater()) {
			original.call(level, entity, event);
		}
	}

	/** In thin air a player's air bar runs down by how hard they work; under water and where there is none, one a tick. */
	@Inject(method = "decreaseAirSupply", at = @At("HEAD"), cancellable = true)
	private void outercraft$thinAirLastsLonger(int currentSupply, CallbackInfoReturnable<Integer> cir) {
		if ((Object) this instanceof Player player && ThinAir.inThinAir(player)) {
			cir.setReturnValue(ThinAir.breathe(player, currentSupply));
		}
	}

	/** The entity event that makes a drowning creature's bubbles. */
	@Unique
	private static final byte DROWNING_BUBBLES = 67;
}
