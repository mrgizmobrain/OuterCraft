package dev.outercraft.client.mixin.sodium;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildBuffers;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderCache;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.BlockRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.tasks.ChunkBuilderMeshingTask;
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.DirectionalVisGraph;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.material.DefaultMaterials;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.TranslucentGeometryCollector;
import net.caffeinemc.mods.sodium.client.world.LevelSlice;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

import dev.outercraft.client.compat.sodium.FluidFold;
import dev.outercraft.client.compat.sodium.FluidTurn;
import dev.outercraft.client.compat.sodium.SeamContext;
import dev.outercraft.client.render.PackTargets;
import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.client.render.seam.SeamCells;
import dev.outercraft.client.render.seam.SeamMeshing;
import dev.outercraft.client.render.seam.SeamView;
import dev.outercraft.client.render.seam.WaterFold;
import dev.outercraft.math.Rot90;

/**
 * Sodium's section builder (as the game's own, see {@code SectionCompilerMixin}). For a section near
 * a cube edge, every cell that belongs to a neighboring face is built here from that face's block,
 * its model turned into place, and Sodium is told the cell is empty so it does not also build it;
 * blocks lying exactly on the edge are built with their edge sides drawn as tops.
 */
@Mixin(ChunkBuilderMeshingTask.class)
abstract class ChunkBuilderMeshingTaskMixin {
	@Unique
	private static final BlockState AIR = Blocks.AIR.defaultBlockState();

	@WrapOperation(method = "execute", at = @At(value = "INVOKE",
			target = "Lnet/caffeinemc/mods/sodium/client/world/LevelSlice;getBlockState(III)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState outercraft$buildNeighboringFaces(LevelSlice slice, int x, int y, int z, Operation<BlockState> original, @Local BlockRenderCache cache,
			@Local BlockRenderer blockRenderer, @Local DirectionalVisGraph occluder, @Local TranslucentGeometryCollector collector, @Local ChunkBuildBuffers buffers) {
		SeamView view = ((SeamContext) (Object) slice).outercraft$view();

		if (view == null) {
			return original.call(slice, x, y, z);
		}

		SeamMeshing.useModels(cache.getBlockModels());

		if (SeamCells.foreign(view, x, y, z)) {
			if (FoldedFaces.FOLDED) {
				// Its own face's manager builds it, in its own map (see FoldedSodium).
				return AIR;
			}

			BlockState state = SeamCells.foreignState(view);

			if (state.isAir() || !SeamCells.known(view)) {
				return AIR;
			}

			// Read before building, which looks up the neighbors and so moves the view on.
			BlockPos source = SeamCells.ownerPos(view).immutable();
			Rot90 turn = SeamCells.foreignTurn(view);

			BlockPos pos = new BlockPos(x, y, z), offset = new BlockPos(x & 15, y & 15, z & 15);

			if (state.getRenderShape() == RenderShape.MODEL) {
				BlockStateModel model = SeamCells.foreignModel(view, state, cache.getBlockModels().get(state), slice, pos);
				PackTargets.sectionMarker.mark(blockRenderer, state, false, x, y, z);
				blockRenderer.renderModel(model, state, pos, offset);
			}

			FluidState fluid = state.getFluidState();

			if (!fluid.isEmpty()) {
				// Built where its own face stores it, so it flows and levels as it does there (and on the edge, is
				// folded over it), then turned into place.
				int fx = source.getX() & 15, fy = source.getY() & 15, fz = source.getZ() & 15;
				FluidFold.begin(SeamMeshing.waterFold(source, slice, state, fluid));
				FluidTurn.begin(turn, fx, fy, fz, x & 15, y & 15, z & 15, buffers.get(DefaultMaterials.SOLID));
				PackTargets.sectionMarker.mark(cache.getFluidRenderer(), state, true, x, y, z);

				try {
					cache.getFluidRenderer().render(slice, state, fluid, source, new BlockPos(fx, fy, fz), collector, buffers);
				} finally {
					FluidTurn.end();
					FluidFold.end();
				}
			}

			if (state.isSolidRender()) {
				occluder.setOpaque(x & 15, y & 15, z & 15);
			}

			return AIR;
		}

		BlockState own = original.call(slice, x, y, z);
		BlockPos pos = new BlockPos(x, y, z);
		// Water lying on the edge, folded over it.
		WaterFold fold = SeamMeshing.waterFold(pos, slice, own, own.getFluidState());

		if (fold != null) {
			FluidFold.begin(fold);
			PackTargets.sectionMarker.mark(cache.getFluidRenderer(), own, true, x, y, z);

			try {
				cache.getFluidRenderer().render(slice, own, own.getFluidState(), pos, new BlockPos(x & 15, y & 15, z & 15), collector, buffers);
			} finally {
				FluidFold.end();
			}

			return AIR;
		}

		BlockStateModel edge = own.isAir() ? null : SeamCells.edgeModel(pos, own, cache.getBlockModels().get(own), slice);

		if (edge == null) {
			return own;
		}

		PackTargets.sectionMarker.mark(blockRenderer, own, false, x, y, z);
		blockRenderer.renderModel(edge, own, pos, new BlockPos(x & 15, y & 15, z & 15));

		if (own.isSolidRender()) {
			occluder.setOpaque(x & 15, y & 15, z & 15);
		}

		return AIR;
	}
}
