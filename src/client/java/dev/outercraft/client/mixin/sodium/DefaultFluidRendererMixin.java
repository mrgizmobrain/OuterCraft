package dev.outercraft.client.mixin.sodium;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.caffeinemc.mods.sodium.client.model.quad.ModelQuadView;
import net.caffeinemc.mods.sodium.client.model.quad.ModelQuadViewMutable;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuilder;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.pipeline.DefaultFluidRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.material.Material;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.TranslucentGeometryCollector;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexEncoder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

import dev.outercraft.client.compat.sodium.FluidFold;
import dev.outercraft.client.compat.sodium.FluidTurn;
import dev.outercraft.client.render.seam.WaterFold;

/**
 * Turns a neighboring face's fluid quads into place as they are written (see {@link FluidTurn}), and folds
 * water lying on a cube edge over it (see {@link FluidFold}).
 */
@Mixin(DefaultFluidRenderer.class)
abstract class DefaultFluidRendererMixin {
	@Shadow
	@Final
	private ChunkVertexEncoder.Vertex[] vertices;

	@Shadow
	private void writeQuad(ChunkModelBuilder builder, TranslucentGeometryCollector collector, Material material, BlockPos offset, ModelQuadView quad, ModelQuadFacing facing,
			boolean flip) {
		throw new AssertionError();
	}

	/**
	 * Water on a cube edge: its side toward the neighboring face's sky is left out, and its top (and the top's
	 * underside) written again, mirrored over the edge (see WaterFold); the quad itself is folded as its
	 * vertices are written (see {@link #outercraft$turnVertices}).
	 *
	 * <p>The underside of a neighboring face's fluid surface (the top face written again, flipped): written into
	 * the solid buffers instead, opaque, so the sky does not show through it (see SeamMeshing.DEEP).
	 */
	@Inject(method = "writeQuad", at = @At("HEAD"), cancellable = true)
	private void outercraft$foldAndUnderside(ChunkModelBuilder builder, TranslucentGeometryCollector collector, Material material, BlockPos offset, ModelQuadView quad,
			ModelQuadFacing facing, boolean flip, CallbackInfo ci) {
		FluidTurn turn = FluidTurn.current();
		FluidFold folding = FluidFold.active();

		// (Once only: not again as the underside is written again into the solid buffers.)
		if (folding != null && (turn == null || !turn.redirecting)) {
			float[] corners = new float[12];

			for (int i = 0; i < 4; i++) {
				corners[i * 3] = dev.outercraft.client.compat.sodium.QuadCorners.x(quad, i);
				corners[i * 3 + 1] = dev.outercraft.client.compat.sodium.QuadCorners.y(quad, i);
				corners[i * 3 + 2] = dev.outercraft.client.compat.sodium.QuadCorners.z(quad, i);
			}

			WaterFold.Part part = folding.fold.classify(corners);

			if (part == WaterFold.Part.FOLDED_SIDE) {
				ci.cancel();
				return;
			}

			if (part == WaterFold.Part.TOP) {
				ModelQuadViewMutable mutable = (ModelQuadViewMutable) quad;
				float[] copy = corners.clone();
				folding.fold.fold(copy);
				folding.fold.mirror(copy);
				Direction out = flip ? folding.fold.side().getOpposite() : folding.fold.side();
				outercraft$setCorners(mutable, copy);
				folding.copying = true;

				try {
					// Mirrored, its corners go round the other way: written flipped to face out.
					writeQuad(builder, collector, material, offset, quad, ModelQuadFacing.fromDirection(out), !flip);
				} finally {
					folding.copying = false;
					outercraft$setCorners(mutable, corners);
				}
			}
		}

		if (turn != null && !turn.redirecting && flip && facing == ModelQuadFacing.NEG_Y) {
			turn.redirecting = true;

			try {
				writeQuad(turn.solid, null, net.caffeinemc.mods.sodium.client.render.chunk.terrain.material.DefaultMaterials.SOLID, offset, quad, facing, flip);
			} finally {
				turn.redirecting = false;
			}

			ci.cancel();
		}
	}

	@org.spongepowered.asm.mixin.Unique
	private static void outercraft$setCorners(ModelQuadViewMutable quad, float[] corners) {
		for (int i = 0; i < 4; i++) {
			quad.setX(i, corners[i * 3]);
			quad.setY(i, corners[i * 3 + 1]);
			quad.setZ(i, corners[i * 3 + 2]);
		}
	}

	@ModifyVariable(method = "writeQuad", at = @At("HEAD"), argsOnly = true)
	private ModelQuadFacing outercraft$turnFacing(ModelQuadFacing facing) {
		FluidTurn turn = FluidTurn.current();
		return turn == null ? facing : turn.facing(facing);
	}

	@Inject(method = "writeQuad", at = @At(value = "INVOKE",
			target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/compile/buffers/ChunkModelBuilder;addSprite(Lnet/minecraft/client/renderer/texture/TextureAtlasSprite;)V"))
	private void outercraft$turnVertices(ChunkModelBuilder builder, TranslucentGeometryCollector collector, Material material, BlockPos offset, ModelQuadView quad,
			ModelQuadFacing facing, boolean flip, CallbackInfo ci) {
		FluidFold folding = FluidFold.active();

		if (folding != null) {
			float[] corner = new float[3];

			for (ChunkVertexEncoder.Vertex v : vertices) {
				corner[0] = v.x - offset.getX();
				corner[1] = v.y - offset.getY();
				corner[2] = v.z - offset.getZ();
				folding.fold.fold(corner, 0);
				v.x = corner[0] + offset.getX();
				v.y = corner[1] + offset.getY();
				v.z = corner[2] + offset.getZ();
			}
		}

		FluidTurn turn = FluidTurn.current();

		if (turn != null) {
			// The top face written again, facing down: its surface's underside.
			turn.apply(vertices, flip && facing == ModelQuadFacing.NEG_Y);
		}
	}
}
