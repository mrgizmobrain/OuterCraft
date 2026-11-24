package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.SpreadingSnowyBlock;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.environment.Terraforming;

/** Grass or mycelium spreading onto dirt counts a little toward terraforming the world it spreads on ({@link Terraforming}). */
@Mixin(SpreadingSnowyBlock.class)
abstract class SpreadingSnowyBlockMixin {
	// The second block set in a random tick is the spread (the first, the block itself dying back to dirt).
	@WrapOperation(method = "randomTick", at = @At(value = "INVOKE", ordinal = 1,
			target = "Lnet/minecraft/server/level/ServerLevel;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"))
	private boolean outercraft$spread(ServerLevel level, BlockPos pos, BlockState state, Operation<Boolean> original) {
		boolean spread = original.call(level, pos, state);

		if (spread) {
			Terraforming.grew(level, pos, Terraforming.Growth.GRASS);
		}

		return spread;
	}
}
