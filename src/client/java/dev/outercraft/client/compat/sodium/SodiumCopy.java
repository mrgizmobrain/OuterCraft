package dev.outercraft.client.compat.sodium;

import org.jspecify.annotations.Nullable;

import net.caffeinemc.mods.sodium.client.world.cloned.ClonedChunkSection;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainerRO;

import dev.outercraft.client.render.seam.SeamView;

/**
 * A neighboring face's section's blocks as Sodium copies them for a build. (Its light is read from the
 * game's light engine instead, as the game's own builder does.)
 */
public record SodiumCopy(@Nullable PalettedContainerRO<BlockState> blocks) implements SeamView.Blocks {
	private static final BlockState AIR = Blocks.AIR.defaultBlockState();

	public static SeamView.Blocks of(@Nullable ClonedChunkSection section) {
		return new SodiumCopy(section == null ? null : section.getBlockData());
	}

	@Override
	public BlockState getBlockState(BlockPos pos) {
		return blocks == null ? AIR : blocks.get(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
	}
}
