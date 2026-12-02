package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.mojang.blaze3d.vertex.VertexSorting;

import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.VisGraph;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.client.render.seam.SeamMeshing;
import dev.outercraft.client.render.seam.SeamRegion;
import dev.outercraft.client.render.seam.SeamView;

/**
 * The game's section builder. For a section near a cube edge, every cell that belongs to a
 * neighboring face is built from that face's block, turned into place ({@link SeamMeshing}), and
 * the game is told the cell is empty so it does not also build it the usual way.
 */
@Mixin(SectionCompiler.class)
abstract class SectionCompilerMixin {
	@Shadow
	@Final
	private boolean cutoutLeaves;

	@Shadow
	@Final
	private BlockStateModelSet blockModelSet;

	@Inject(method = "compile", at = @At("HEAD"))
	private void outercraft$noteModels(SectionPos sectionPos, RenderSectionRegion region, VertexSorting vertexSorting, SectionBufferBuilderPack builders,
			CallbackInfoReturnable<SectionCompiler.Results> cir) {
		SeamMeshing.useModels(blockModelSet);
	}

	@WrapOperation(
			method = "compile",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/RenderSectionRegion;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
	private BlockState outercraft$buildNeighboringFaces(RenderSectionRegion region, BlockPos pos, Operation<BlockState> original, @Local VisGraph visGraph,
			@Local ModelBlockRenderer blockRenderer, @Local FluidRenderer fluidRenderer, @Local(ordinal = 0) BlockQuadOutput quadOutput,
			@Local(ordinal = 1) BlockQuadOutput opaqueQuadOutput, @Local FluidRenderer.Output fluidOutput) {
		SeamView view = ((SeamRegion) region).outercraft$view();

		if (view == null) {
			return original.call(region, pos);
		}

		if (SeamMeshing.buildForeignCell(view, region, pos, visGraph, blockRenderer, fluidRenderer, quadOutput, opaqueQuadOutput, fluidOutput, cutoutLeaves,
				blockModelSet)) {
			return Blocks.AIR.defaultBlockState();
		}

		BlockState own = original.call(region, pos);

		if (SeamMeshing.buildEdgeCell(pos, own, region, visGraph, blockRenderer, fluidRenderer, quadOutput, opaqueQuadOutput, fluidOutput, cutoutLeaves, blockModelSet)) {
			return Blocks.AIR.defaultBlockState();
		}

		return own;
	}
}
