package dev.outercraft.client.render.seam;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Answers a snapshot's questions about a cell from the face that owns it. */
public final class SeamLookup {
	private static final BlockState AIR = Blocks.AIR.defaultBlockState();

	private SeamLookup() {
	}

	/**
	 * The block at a position given in the viewer's map or in a neighboring face's map: whatever the
	 * owning face stores there.
	 */
	public static BlockState state(SeamView view, SeamRegion region, BlockPos pos) {
		if (!view.resolve(pos.getX(), pos.getY(), pos.getZ())) {
			return AIR;
		}

		BlockPos.MutableBlockPos at = view.ownerPos;

		if (view.owner == view.viewer) {
			return view.inSnapshot(at.getX(), at.getY(), at.getZ()) ? region.outercraft$ownState(at) : AIR;
		}

		return SeamCells.seenFromViewer(view, view.foreignState(at));
	}

	/** Whether a position is one of the viewer's own cells, inside the snapshot. */
	public static boolean isOwnCell(SeamView view, BlockPos pos) {
		return view.resolve(pos.getX(), pos.getY(), pos.getZ()) && view.owner == view.viewer && view.ownerPos.equals(pos)
				&& view.inSnapshot(pos.getX(), pos.getY(), pos.getZ());
	}

	/** Where the owning face stores the cell at a position (the position itself if it is the owner's). */
	public static BlockPos storedAt(SeamView view, BlockPos pos) {
		return view.resolve(pos.getX(), pos.getY(), pos.getZ()) ? view.ownerPos : pos;
	}
}
