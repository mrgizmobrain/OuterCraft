package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityFluidInteraction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.physics.ForeignCells;

/** Past a boundary, in its own face's map still, something is in the next face's water and lava too (see {@link ForeignCells}): from its side, so all of a cell is full. */
@Mixin(EntityFluidInteraction.class)
abstract class EntityFluidInteractionMixin {
	@ModifyExpressionValue(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/EntityFluidInteraction;hasFluidAndLoaded(Lnet/minecraft/world/level/Level;IIIIII)Z"))
	private boolean outercraft$orTheNextFaces(boolean own, Entity entity, boolean ignoreCurrent) {
		return own || ForeignCells.near(entity.level(), entity.getBoundingBox());
	}

	@WrapOperation(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/BlockGetter;getFluidState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/material/FluidState;"))
	private FluidState outercraft$theNextFacesFluid(BlockGetter level, BlockPos pos, Operation<FluidState> original) {
		FluidState own = original.call(level, pos);
		return own.isEmpty() ? ForeignCells.fluid(level, pos) : own;
	}

	@WrapOperation(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/material/FluidState;getHeight(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F"))
	private float outercraft$fromItsSide(FluidState fluid, BlockGetter level, BlockPos pos, Operation<Float> original) {
		return level.getFluidState(pos).isEmpty() ? 1 : original.call(fluid, level, pos);
	}

	@WrapOperation(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/material/FluidState;getHeightForCamera(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)F"))
	private float outercraft$fromItsSideForTheEyes(FluidState fluid, BlockGetter level, BlockPos pos, Operation<Float> original) {
		return level.getFluidState(pos).isEmpty() ? 1 : original.call(fluid, level, pos);
	}

	@WrapOperation(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/material/FluidState;getFlow(Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 outercraft$flowTurned(FluidState fluid, BlockGetter level, BlockPos pos, Operation<Vec3> original) {
		BlockPos kept = level.getFluidState(pos).isEmpty() ? ForeignCells.kept(pos.getX(), pos.getY(), pos.getZ()) : null;
		return kept == null ? original.call(fluid, level, pos) : ForeignCells.flow(level, fluid, pos, kept);
	}
}
