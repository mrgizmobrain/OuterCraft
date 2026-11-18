package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.phys.BlockHitResult;

import dev.outercraft.interact.SeamInteraction;

/** Client half (the instant prediction) of using an item on something across a cube edge. */
@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeMixin {
	@WrapMethod(method = "performUseItemOn")
	private InteractionResult outercraft$useAcrossFaces(LocalPlayer player, InteractionHand hand, BlockHitResult hit, Operation<InteractionResult> original) {
		return SeamInteraction.useItemOn(player, player.level(), hit, h -> original.call(player, hand, h));
	}
}
