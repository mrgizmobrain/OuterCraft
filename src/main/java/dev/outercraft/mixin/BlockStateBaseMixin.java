package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.environment.Flames;

/**
 * A flame cannot survive in a vacuum ({@link Flames}): torches and lanterns cannot be placed there, fire
 * cannot be struck or set there, and fire that starts anyway is put out as it is placed.
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class BlockStateBaseMixin {
	@Inject(method = "canSurvive", at = @At("HEAD"), cancellable = true)
	private void outercraft$noFlameInAVacuum(LevelReader level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (Flames.smothered((BlockState) (Object) this, level, pos)) {
			cir.setReturnValue(false);
		}
	}
}
