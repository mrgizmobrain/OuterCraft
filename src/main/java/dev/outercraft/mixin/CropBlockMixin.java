package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.environment.Terraforming;

/** A crop ripening, by itself or with bone meal, counts a little toward terraforming the world it grows on ({@link Terraforming}). */
@Mixin(CropBlock.class)
abstract class CropBlockMixin {
	@Inject(method = "randomTick", at = @At("TAIL"))
	private void outercraft$ripened(BlockState state, ServerLevel level, BlockPos pos, RandomSource random, CallbackInfo ci) {
		count(state, level, pos);
	}

	@Inject(method = "growCrops", at = @At("TAIL"))
	private void outercraft$ripenedWithBoneMeal(Level level, BlockPos pos, BlockState state, CallbackInfo ci) {
		if (level instanceof ServerLevel serverLevel) {
			count(state, serverLevel, pos);
		}
	}

	/** Counts the crop if it was not ripe before and is now. */
	private void count(BlockState before, ServerLevel level, BlockPos pos) {
		CropBlock self = (CropBlock) (Object) this;
		BlockState now = level.getBlockState(pos);

		if (!self.isMaxAge(before) && now.is(self) && self.isMaxAge(now)) {
			Terraforming.grew(level, pos, Terraforming.Growth.CROP);
		}
	}
}
