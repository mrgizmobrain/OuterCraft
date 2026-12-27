package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;

import dev.outercraft.environment.OpenSkyFreeze;
import dev.outercraft.physics.Weightless;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * Water and lava treat the edge of a face's map as a wall. They could not be placed past it anyway
 * ({@link LevelMixin}), but without this they would keep leaning toward the drop they think is there.
 * And on frozen worlds they freeze under the open sky ({@link OpenSkyFreeze}): a placed or flowing
 * fluid ticks as soon as it is set down, so that is where it freezes. Where nothing pulls (an asteroid
 * cluster, a body's hollow core) nothing makes a fluid run anywhere, so it stays where it is put (water
 * boils away there anyway, see {@link dev.outercraft.environment.DayLayers}).
 */
@Mixin(FlowingFluid.class)
abstract class FlowingFluidMixin {
	@Inject(method = "canMaybePassThrough", at = @At("HEAD"), cancellable = true)
	private void outercraft$stopAtCubeEdge(BlockGetter level, BlockPos sourcePos, BlockState sourceState, Direction direction, BlockPos testPos, BlockState testState, FluidState testFluidState, CallbackInfoReturnable<Boolean> cir) {
		if (level instanceof Level real && UniverseDimension.is(real) && !Seams.holdsCell(testPos.getX(), testPos.getY(), testPos.getZ())) {
			cir.setReturnValue(false);
		}
	}

	/** (On top of an edge the map has one more cell, and nothing under it: with a drop there, all water near ran only that way.) */
	@Inject(method = "isWaterHole", at = @At("HEAD"), cancellable = true)
	private void outercraft$noDropPastCubeEdge(BlockGetter level, BlockPos topPos, BlockState topState, BlockPos bottomPos, BlockState bottomState, CallbackInfoReturnable<Boolean> cir) {
		if (level instanceof Level real && UniverseDimension.is(real) && !Seams.holdsCell(bottomPos.getX(), bottomPos.getY(), bottomPos.getZ())) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void outercraft$freezeUnderOpenSky(ServerLevel level, BlockPos pos, BlockState blockState, FluidState fluidState, CallbackInfo ci) {
		BlockState frozen = OpenSkyFreeze.frozen(level, pos, blockState, fluidState);

		if (frozen != null) {
			level.setBlockAndUpdate(pos, frozen);
			ci.cancel();
		} else if (Weightless.at(level, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5)) {
			ci.cancel();
		}
	}
}
