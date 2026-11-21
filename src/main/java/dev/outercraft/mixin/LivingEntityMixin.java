package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.physics.SpacePhysics;

/** Hands a mob's or player's per-tick movement to {@link SpacePhysics} when it is high above a body. */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
	@WrapMethod(method = "travel")
	private void outercraft$travelInSpace(Vec3 input, Operation<Void> original) {
		SpacePhysics.travel((LivingEntity) (Object) this, input, keys -> original.call(keys));
	}

	/** Gliding wears an elytra out; coasting through space with it open (needed to fire rockets) does not. */
	@WrapWithCondition(
			method = "updateFallFlying",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;hurtAndBreak(ILnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/entity/EquipmentSlot;)V"))
	private boolean outercraft$noElytraWearInSpace(ItemStack stack, int amount, LivingEntity owner, EquipmentSlot slot) {
		return SpacePhysics.blendOf(owner) < 1;
	}
}
