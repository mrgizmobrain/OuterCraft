package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

import dev.outercraft.handoff.Footing;
import dev.outercraft.interact.SeamInteraction;

/** Server half of using an item on, or placing a block against, something across a cube edge; and of digging there. */
@Mixin(ServerPlayerGameMode.class)
abstract class ServerPlayerGameModeMixin {
	@Shadow
	@Final
	protected ServerPlayer player;

	/** What drops falls the way the player does ({@link Footing#drops}). */
	@WrapMethod(method = "destroyBlock")
	private boolean outercraft$dropsByThePlayer(BlockPos pos, Operation<Boolean> original) {
		return Footing.digging(player, () -> original.call(pos));
	}

	@WrapMethod(method = "useItemOn")
	private InteractionResult outercraft$useAcrossFaces(ServerPlayer player, Level level, ItemStack stack, InteractionHand hand, BlockHitResult hit, Operation<InteractionResult> original) {
		return SeamInteraction.useItemOn(player, level, hit, h -> original.call(player, level, stack, hand, h));
	}
}
