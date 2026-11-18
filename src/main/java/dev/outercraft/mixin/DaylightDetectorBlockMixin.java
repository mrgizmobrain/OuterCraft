package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DaylightDetectorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.environment.SkyContext;

/** A daylight sensor reads the sky over its own face. */
@Mixin(DaylightDetectorBlock.class)
abstract class DaylightDetectorBlockMixin {
	@Inject(method = "updateSignalStrength", at = @At("HEAD"))
	private static void outercraft$skyOverTheSensor(BlockState state, Level level, BlockPos pos, CallbackInfo ci) {
		SkyContext.set(level, Vec3.atCenterOf(pos));
	}

	@Inject(method = "updateSignalStrength", at = @At("RETURN"))
	private static void outercraft$skyOverTheSensorDone(BlockState state, Level level, BlockPos pos, CallbackInfo ci) {
		SkyContext.set(level, null);
	}
}
