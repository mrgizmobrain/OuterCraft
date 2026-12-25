package dev.outercraft.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonStructureResolver;

import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * Pistons at a cube's edge (2026-12-24): one that would move a block out of the cells its face's map owns stays put,
 * as against anything it cannot push.
 *
 * <p>Past the seam that map holds nothing, which reads as empty: blocks were pushed there, where none can be set (see
 * {@link LevelMixin}), and were gone. And a cell on the seam that the map only keeps a copy of (see
 * {@link dev.outercraft.universe.SharedCells}) is put back as its owner's at once: a block pushed into one was gone too,
 * and one pulled out of one stayed there as well, so that there were two.
 */
@Mixin(PistonStructureResolver.class)
abstract class PistonStructureResolverMixin {
	@Shadow
	@Final
	private Level level;

	@Shadow
	@Final
	private boolean extending;

	/** Where the head goes, for a piston on its way out. */
	@Shadow
	@Final
	private BlockPos startPos;

	@Shadow
	@Final
	private Direction pushDirection;

	@Shadow
	@Final
	private List<BlockPos> toPush;

	@ModifyReturnValue(method = "resolve", at = @At("RETURN"))
	private boolean outercraft$notOverAnEdge(boolean moves) {
		if (!moves || !UniverseDimension.is(level)) {
			return moves;
		}

		if (extending && !outercraft$owned(startPos)) {
			return false;
		}

		for (BlockPos pos : toPush) {
			if (!outercraft$owned(pos) || !outercraft$owned(pos.relative(pushDirection))) {
				return false;
			}
		}

		return true;
	}

	@Unique
	private static boolean outercraft$owned(BlockPos pos) {
		return Seams.ownsCell(pos.getX(), pos.getY(), pos.getZ());
	}
}
