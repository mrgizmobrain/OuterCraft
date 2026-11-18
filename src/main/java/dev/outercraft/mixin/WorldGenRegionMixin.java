package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/** The same rule as {@link LevelMixin}, for trees, ores and structures placed during world generation. */
@Mixin(WorldGenRegion.class)
abstract class WorldGenRegionMixin {
	@SuppressWarnings("deprecation") // getLevel(): fine here, only the dimension type is read
	@Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"), cancellable = true)
	private void outercraft$keepUnownedCellsEmpty(BlockPos pos, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> cir) {
		if (!state.isAir() && UniverseDimension.is(((WorldGenRegion) (Object) this).getLevel()) && !Seams.ownsCell(pos.getX(), pos.getY(), pos.getZ())) {
			cir.setReturnValue(false);
		}
	}
}
