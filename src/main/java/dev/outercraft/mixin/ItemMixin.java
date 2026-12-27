package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

import dev.outercraft.interact.RoundAim;

/**
 * Buckets, bottles, boats, lily pads and eggs of water creatures look for the water or the block they are used on by themselves: for a
 * player who has planets drawn as balls (Phase 10) they find what that one sees there.
 */
@Mixin(Item.class)
abstract class ItemMixin {
	@Inject(method = "getPlayerPOVHitResult", at = @At("HEAD"), cancellable = true)
	private static void outercraft$whereTheySeeIt(Level level, Player player, ClipContext.Fluid fluid, CallbackInfoReturnable<BlockHitResult> cir) {
		RoundAim aim = RoundAim.of(player, player.position(), player.getEyePosition(), player.getLookAngle());

		if (aim != null) {
			cir.setReturnValue(aim.block(player.blockInteractionRange(), ClipContext.Block.OUTLINE, fluid));
		}
	}
}
