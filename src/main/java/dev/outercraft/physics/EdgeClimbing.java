package dev.outercraft.physics;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LadderBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Climbing ladders, vines and the like that start right at a cube edge.
 *
 * <p>The game only lets you climb when the block at your feet is climbable. Along an edge, the row of
 * cells exactly on the boundary belongs to only one of the two faces, so on the other face's wall the
 * lowest ladder there can be is one block up. Someone stepping over the edge onto that face lands with
 * their feet in the boundary cell, which their new map can never hold anything in, and would fall
 * straight back over the edge before reaching the ladder. Here, when the feet are in a cell the map
 * cannot hold, the block above the feet counts instead.
 */
public final class EdgeClimbing {
	private EdgeClimbing() {
	}

	/**
	 * The climbable block that something with its feet in {@code feet} holds on to although the game's
	 * own check finds nothing at the feet, or null. Only in the cells along an edge that a face's map
	 * cannot hold.
	 */
	public static @Nullable BlockPos heldAbove(Level level, BlockPos feet) {
		if (!UniverseDimension.is(level)) {
			return null;
		}

		Frame frame = Universe.layout().frameAt(feet.getX(), feet.getY(), feet.getZ());

		if (frame == null || !frame.isFace()) {
			return null;
		}

		FaceTransform map = frame.transform();

		if (map.ownsPlotCell(feet.getX(), feet.getY(), feet.getZ())) {
			return null;
		}

		BlockPos above = feet.above();
		return map.ownsPlotCell(above.getX(), above.getY(), above.getZ()) && level.getBlockState(above).is(BlockTags.CLIMBABLE) ? above : null;
	}

	/** Whether feet at this spot of a face's map would be climbing (the block at the feet, or {@link #heldAbove}). */
	public static boolean climbableAt(Level level, double x, double y, double z) {
		BlockPos feet = BlockPos.containing(x, y, z);
		return level.getBlockState(feet).is(BlockTags.CLIMBABLE) || heldAbove(level, feet) != null;
	}

	/** Whether feet at this spot of a map are in a ladder or the like that goes on up or down there, not only across: one put up to be climbed by that map's up. */
	public static boolean runsUp(Level level, Vec3 at) {
		BlockPos feet = BlockPos.containing(at);
		return isClimbable(level, feet) && (isClimbable(level, feet.above()) || isClimbable(level, feet.below()));
	}

	private static boolean isClimbable(Level level, BlockPos pos) {
		return ForeignCells.state(level, pos, level.getBlockState(pos)).is(BlockTags.CLIMBABLE);
	}

	/**
	 * Which way (as a yaw) someone holding on with their feet at this spot should face to push into
	 * what they hold: toward the wall a ladder or vine hangs on. Null if it hangs on no wall (scaffolding,
	 * twisting vines) or nothing is held.
	 */
	public static @Nullable Float wallYaw(Level level, double x, double y, double z) {
		BlockPos feet = BlockPos.containing(x, y, z);
		BlockPos held = level.getBlockState(feet).is(BlockTags.CLIMBABLE) ? feet : heldAbove(level, feet);

		if (held == null) {
			return null;
		}

		BlockState state = level.getBlockState(held);

		if (state.hasProperty(LadderBlock.FACING)) {
			return state.getValue(LadderBlock.FACING).getOpposite().toYRot();
		}

		if (state.getBlock() instanceof VineBlock) {
			for (Direction side : Direction.Plane.HORIZONTAL) {
				if (state.getValue(VineBlock.PROPERTY_BY_DIRECTION.get(side))) {
					return side.toYRot();
				}
			}
		}

		return null;
	}

	/** Whether anything climbable is within a block of feet at this spot: at or above the feet, or beside either. A cheap first check. */
	public static boolean near(Level level, double x, double y, double z) {
		BlockPos feet = BlockPos.containing(x, y, z);

		for (BlockPos pos : BlockPos.betweenClosed(feet.offset(-1, 0, -1), feet.offset(1, 1, 1))) {
			if (level.getBlockState(pos).is(BlockTags.CLIMBABLE)) {
				return true;
			}
		}

		return false;
	}
}
