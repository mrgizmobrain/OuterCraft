package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.physics.Weightless;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * Sand, gravel, concrete powder and anvils stay where they are put when nothing pulls on them, and where they rest on
 * the seam between two faces (see {@link dev.outercraft.universe.Seams#restsOnSeam}).
 */
@Mixin(FallingBlock.class)
abstract class FallingBlockMixin {
	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void outercraft$noFallingWhereWeightless(BlockState state, ServerLevel level, BlockPos pos, RandomSource random, CallbackInfo ci) {
		if (Weightless.at(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)
				|| UniverseDimension.is(level) && Seams.restsOnSeam(pos.getX(), pos.getY(), pos.getZ())) {
			ci.cancel();
		}
	}
}
