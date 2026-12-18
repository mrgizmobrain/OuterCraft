package dev.outercraft.environment;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;

import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * On a frozen world, water and lava left under the open sky freeze as soon as they settle or start to
 * flow: water to ice, lava to obsidian. Under anything at all (a roof, glass, the crust over the
 * warm caverns) they stay liquid, and anywhere once the world is terraformed all the way.
 */
public final class OpenSkyFreeze {
	private OpenSkyFreeze() {
	}

	/**
	 * What a fluid block about to tick becomes, or null if it stays as it is: only a plain water or
	 * lava block (not a waterlogged one), on a frozen world, with nothing over it.
	 */
	public static @Nullable BlockState frozen(Level level, BlockPos pos, BlockState blockState, FluidState fluidState) {
		if (!(blockState.getBlock() instanceof LiquidBlock) || !UniverseDimension.is(level)) {
			return null;
		}

		Frame frame = Universe.layout().frameAt(pos.getX(), pos.getY(), pos.getZ());

		// Once a frozen world is terraformed all the way, it is warm enough for water to stay water.
		if (frame == null || !frame.isFace() || !PlanetTraits.is(frame.body(), PlanetTraits::frozen) || Terraforming.cold(Terraforming.progress(frame.body())) <= 0
				|| !underOpenSky(level, pos)) {
			return null;
		}

		if (fluidState.is(FluidTags.WATER)) {
			return Blocks.ICE.defaultBlockState();
		}

		return fluidState.is(FluidTags.LAVA) ? Blocks.OBSIDIAN.defaultBlockState() : null;
	}

	/** Whether a place is on a frozen world terraformed all the way: warm enough for water to stay water anywhere. */
	public static boolean warmed(BlockPos pos) {
		Frame frame = Universe.layout().groundFrameAt(pos.getX(), pos.getZ());
		return frame != null && frame.isFace() && PlanetTraits.is(frame.body(), PlanetTraits::frozen) && Terraforming.cold(Terraforming.progress(frame.body())) <= 0;
	}

	/** Whether nothing is over a block: it is the highest block of its column that is not air. */
	public static boolean underOpenSky(Level level, BlockPos pos) {
		return level.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX(), pos.getZ()) <= pos.getY() + 1;
	}
}
