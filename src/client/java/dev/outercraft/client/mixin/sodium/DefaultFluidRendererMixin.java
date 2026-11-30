package dev.outercraft.client.mixin.sodium;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.caffeinemc.mods.sodium.client.model.quad.ModelQuadView;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuilder;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.DefaultFluidRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.material.Material;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.TranslucentGeometryCollector;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.minecraft.core.BlockPos;

import dev.outercraft.client.compat.sodium.FluidTurn;

/** Turns a neighboring face's fluid quads into place as they are written (see {@link FluidTurn}). */
@Mixin(DefaultFluidRenderer.class)
abstract class DefaultFluidRendererMixin {
	@Shadow
	@Final
	private ChunkVertexEncoder.Vertex[] vertices;

	@ModifyVariable(method = "writeQuad", at = @At("HEAD"), argsOnly = true)
	private ModelQuadFacing outercraft$turnFacing(ModelQuadFacing facing) {
		FluidTurn turn = FluidTurn.current();
		return turn == null ? facing : turn.facing(facing);
	}

	@Inject(method = "writeQuad", at = @At(value = "INVOKE",
			target = "Lnet/caffeinemc/mods/sodium/client/model/quad/ModelQuadView;sodium$getSprite()Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;"))
	private void outercraft$turnVertices(ChunkModelBuilder builder, TranslucentGeometryCollector collector, Material material, BlockPos offset, ModelQuadView quad,
			ModelQuadFacing facing, boolean flip, CallbackInfo ci) {
		FluidTurn turn = FluidTurn.current();

		if (turn != null) {
			turn.apply(vertices);
		}
	}
}
