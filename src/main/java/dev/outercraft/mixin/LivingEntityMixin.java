package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.nether.BandMovement;
import dev.outercraft.physics.SpacePhysics;

/** Hands a mob's or player's per-tick movement to {@link SpacePhysics} when it is high above a body. */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
	@WrapMethod(method = "travel")
	private void outercraft$travelInSpace(Vec3 input, Operation<Void> original) {
		SpacePhysics.travel((LivingEntity) (Object) this, input, keys -> original.call(keys));
	}

	/**
	 * In the Nether's band the game's rounding of slow movement to a stop is left out: the black hole's pull far off is a
	 * slow drift, built up tick by tick, which it would otherwise wipe out every tick (see BandMovement).
	 */
	@ModifyConstant(method = "aiStep", constant = {@Constant(doubleValue = 0.003),
			@Constant(doubleValue = 9.0E-6)})
	private double outercraft$noRoundingInTheBand(double least) {
		return BandMovement.applies((LivingEntity) (Object) this) ? 0 : least;
	}

	/** In the Nether's band a jump is a push off what is under one's own feet, whichever way up those are ({@link BandMovement}). */
	@WrapWithCondition(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;jumpFromGround()V"))
	private boolean outercraft$ownJumpInTheBand(LivingEntity self) {
		return !BandMovement.applies(self);
	}

	/** Gliding wears an elytra out; coasting through space with it open (needed to fire rockets) does not. */
	@WrapWithCondition(
			method = "updateFallFlying",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;hurtAndBreak(ILnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;)V"))
	private boolean outercraft$noElytraWearInSpace(ItemStack stack, int amount, LivingEntity owner, EquipmentSlot slot) {
		return SpacePhysics.blendOf(owner) < 1;
	}
}
