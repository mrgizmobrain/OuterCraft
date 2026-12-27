package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

import dev.outercraft.interact.RoundReach;

/** What a bucket is emptied against at a planet's edge goes onto the next face for a player who has the planet drawn as a ball (Phase 10), as blocks do. */
@Mixin(BucketItem.class)
abstract class BucketItemMixin {
	@ModifyExpressionValue(method = "use", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/BucketItem;getPlayerPOVHitResult(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/level/ClipContext$Fluid;)Lnet/minecraft/world/phys/BlockHitResult;"))
	private BlockHitResult outercraft$emptyOverTheEdge(BlockHitResult hit, Level level, Player player, InteractionHand hand) {
		return RoundReach.besideOverTheEdge(player, hit);
	}
}
