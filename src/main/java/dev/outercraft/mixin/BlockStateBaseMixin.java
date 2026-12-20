package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.WeatheringCopper;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.environment.Flames;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * A flame cannot survive in a vacuum ({@link Flames}): torches and lanterns cannot be placed there, fire
 * cannot be struck or set there, and fire that starts anyway is put out as it is placed. Nor does copper
 * oxidize there, with no air to do it (asked for on 2026-12-01): it keeps its color where there is no air,
 * in space and on airless worlds, outside rooms with air of their own.
 */
@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class BlockStateBaseMixin {
	@Inject(method = "canSurvive", at = @At("HEAD"), cancellable = true)
	private void outercraft$noFlameInAVacuum(LevelReader level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (Flames.smothered((BlockState) (Object) this, level, pos)) {
			cir.setReturnValue(false);
		}
	}

	/**
	 * What rests on the seam between two faces is held up by the ground across it (see
	 * {@link dev.outercraft.universe.Seams#restsOnSeam}): kelp, plants and carpets there are not uprooted for want of
	 * the block under them, which each face's ground, made apart, need not agree on.
	 */
	@Inject(method = "canSurvive", at = @At("RETURN"), cancellable = true)
	private void outercraft$heldUpAtTheSeam(LevelReader level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ() && level instanceof ServerLevel server && UniverseDimension.is(server)
				&& Seams.restsOnSeam(pos.getX(), pos.getY(), pos.getZ())) {
			cir.setReturnValue(true);
		}
	}

	@Inject(method = "randomTick", at = @At("HEAD"), cancellable = true)
	private void outercraft$noRustInAVacuum(ServerLevel level, BlockPos pos, RandomSource random, CallbackInfo ci) {
		if (((BlockState) (Object) this).getBlock() instanceof WeatheringCopper && Flames.vacuumAt(level, pos)) {
			ci.cancel();
		}
	}
}
