package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;

import dev.outercraft.players.Tilts;

/**
 * An item a tilted player throws (the drop key) goes where they look, its little lift along their own up: the game
 * throws it by their yaw and pitch alone, which are measured inside their tilt (see {@link ProjectileMixin}).
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityDropMixin {
	@ModifyReturnValue(method = "createItemStackToDrop", at = @At("RETURN"))
	private @Nullable ItemEntity outercraft$throwTilted(@Nullable ItemEntity dropped, ItemStack stack, boolean randomly, boolean thrownFromHand) {
		if (dropped != null && !randomly && Tilts.tilted((LivingEntity) (Object) this)) {
			dropped.setDeltaMovement(Tilts.turn((LivingEntity) (Object) this, dropped.getDeltaMovement()));
		}

		return dropped;
	}
}
