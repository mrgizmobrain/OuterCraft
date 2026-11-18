package dev.outercraft.client.render.seam;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/** Added by mixin to the game's per-section block snapshot ({@code RenderSectionRegion}). */
public interface SeamRegion {
	@Nullable SeamView outercraft$view();

	void outercraft$setView(@Nullable SeamView view);

	/** The block at a position of the snapshot's own map, straight from the snapshot. Only valid inside it. */
	BlockState outercraft$ownState(BlockPos pos);
}
