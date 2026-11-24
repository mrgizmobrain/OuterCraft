package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.StemBlock;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.environment.Terraforming;

/** A melon or pumpkin growing by its stem counts a little toward terraforming the world it grows on ({@link Terraforming}). */
@Mixin(StemBlock.class)
abstract class StemBlockMixin {
	// The first block set with updates in a random tick is the fruit (the second, the stem turning to it).
	@WrapOperation(method = "randomTick", at = @At(value = "INVOKE", ordinal = 0,
			target = "Lnet/minecraft/server/level/ServerLevel;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"))
	private boolean outercraft$fruitGrew(ServerLevel level, BlockPos pos, BlockState state, Operation<Boolean> original) {
		boolean grew = original.call(level, pos, state);

		if (grew) {
			Terraforming.grew(level, pos, Terraforming.Growth.CROP);
		}

		return grew;
	}
}
