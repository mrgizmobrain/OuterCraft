package dev.outercraft.client.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.client.render.seam.SeamCells;
import dev.outercraft.client.render.seam.SeamMeshing;
import dev.outercraft.math.Rot90;

/**
 * A block lying exactly on a cube edge is part of both faces' ground. Its side that looks into the
 * neighboring face's sky is drawn with the block's top (turned to face that way, and shaded like a
 * top), so grass reads as grass from both faces instead of showing its dirt side on one of them;
 * unless it stands up out of either face's ground, when it keeps its side (see {@link SeamMeshing#edgeTopTurn}).
 */
@Mixin(ModelBlockRenderer.class)
abstract class ModelBlockRendererMixin {
	@WrapOperation(
			method = {"tesselateAmbientOcclusion", "tesselateFlat"},
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/block/dispatch/BlockStateModelPart;getQuads(Lnet/minecraft/core/Direction;)Ljava/util/List;"))
	private List<BakedQuad> outercraft$edgeBlocksShowTheirTop(BlockStateModelPart part, Direction direction, Operation<List<BakedQuad>> original,
			@Local(argsOnly = true) BlockAndTintGetter level, @Local(argsOnly = true) BlockState state, @Local(argsOnly = true) BlockPos pos) {
		if (direction != null && direction != Direction.UP && !(part instanceof SeamCells.Turned)) {
			// The section's snapshot answers for cells of the neighboring face too.
			Rot90 turn = SeamMeshing.edgeTopTurn(pos, direction, state, toward -> level.getBlockState(pos.relative(toward)).isSolidRender());

			if (turn != null) {
				return SeamMeshing.edgeTops(original.call(part, Direction.UP), turn);
			}
		}

		return original.call(part, direction);
	}
}
