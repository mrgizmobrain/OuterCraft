package dev.outercraft.client.render.seam;

import java.util.List;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.client.renderer.v1.Renderer;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.MutableMesh;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.state.level.BlockBreakingRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSeams;
import dev.outercraft.client.round.RoundThings;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.Seams;

/**
 * Cracks in a block being dug that is drawn elsewhere than where it is in the camera's map: over a planet's edge, or anywhere on a
 * planet drawn as a ball (Phase 10). They lie on the very surface they are in, so each of their corners goes where the block's own is
 * drawn. (Until 2026-12-26 a block dug over an edge had none: the game leaves out those too far off in its map.)
 */
public final class MovedCracks {
	/** They are drawn a hair closer to the camera than the block, whose corners the graphics card works out less exactly. */
	private static final double CLOSER = 0.998;
	/** {@link BlockStateModel#hasMaterialFlag}: something of it can be seen through. */
	private static final int SEE_THROUGH = 1;

	private MovedCracks() {
	}

	/** How far off, squared, a block is seen from a place in the camera's map. */
	public static double distanceSqr(BlockPos pos, Vec3 from) {
		Seams.Pair pair = ClientSeams.toPlayer(pos.getX(), pos.getZ());
		Vec3 middle = Vec3.atCenterOf(pos);
		return (pair == null ? middle : pair.map(middle)).distanceToSqr(from);
	}

	/** Draws those the game would draw in the wrong place, and takes them off its list. */
	public static void submit(PoseStack poseStack, SubmitNodeCollector collector, LevelRenderState state) {
		if (!state.blockBreakingRenderStates.isEmpty()) {
			RoundView round = RoundThings.here();
			state.blockBreakingRenderStates.removeIf(cracks -> submit(poseStack, collector, state.cameraRenderState.pos, round, cracks));
		}
	}

	private static boolean submit(PoseStack poseStack, SubmitNodeCollector collector, Vec3 camera, RoundView round, BlockBreakingRenderState cracks) {
		BlockPos pos = cracks.blockPos();
		Vec3 center = Vec3.atCenterOf(pos);
		CubeFace face = round == null ? null : round.faceAt(pos);
		Vector3d middle = face == null ? null : round.fromCamera(center.x, center.y, center.z);
		Seams.Pair pair = middle == null ? ClientSeams.toPlayer(pos.getX(), pos.getZ()) : null;

		if (middle == null && pair == null) {
			return false;
		}

		if (cracks.blockState().getRenderShape() != RenderShape.MODEL) {
			return true;
		}

		poseStack.pushPose();

		if (middle != null) {
			RoundThings.block(round, face, poseStack, middle, round.axesAt(center.x, center.y, center.z));
		} else {
			Vec3 corner = pair.map(Vec3.atLowerCornerOf(pos)).subtract(camera);
			float[] m = pair.rotation().toColumnMajor3x3();
			poseStack.translate(corner.x, corner.y, corner.z);
			poseStack.mulPose(new Matrix4f(m[0], m[1], m[2], 0, m[3], m[4], m[5], 0, m[6], m[7], m[8], 0, 0, 0, 0, 1));
		}

		// In the block's own axes as it lies, by which the picture of the cracks is spread over it.
		BlockStateModel model = Minecraft.getInstance().getModelManager().getBlockStateModelSet().get(cracks.blockState());
		collector.submitBreakingBlockModel(poseStack, List.of(), mesh(cracks.blockState(), pos, model, middle == null ? null : face, poseStack.last().pose()).immutableCopy(), cracks.progress(),
				model.hasMaterialFlag(SEE_THROUGH));
		poseStack.popPose();
		return true;
	}

	/** The block's surfaces with their corners where they are drawn, still in its own axes as {@code lies} has them. On a planet drawn as a ball {@code round} is its face. */
	private static MutableMesh mesh(BlockState state, BlockPos pos, BlockStateModel model, @Nullable CubeFace round, Matrix4fc lies) {
		MutableMesh mesh = Renderer.get().mutableMesh();
		RandomSource random = RandomSource.createThreadLocalInstance();
		random.setSeed(state.getSeed(pos));
		model.emitQuads(mesh.emitter(), BlockAndTintGetter.EMPTY, pos, state, random, side -> false);
		Vec3 offset = state.getOffset(pos);
		Matrix4f back = lies.invert(new Matrix4f());
		Vector3f corner = new Vector3f();

		mesh.forEachMutable(quad -> {
			for (int i = 0; i < 4; i++) {
				corner.set((float) (quad.x(i) + offset.x), (float) (quad.y(i) + offset.y), (float) (quad.z(i) + offset.z));
				Vector3d drawn = round != null ? RoundThings.drawnOfBlock(round, pos.getX() + (double) corner.x, pos.getY() + (double) corner.y, pos.getZ() + (double) corner.z) : null;

				if (drawn == null) {
					lies.transformPosition(corner);
				} else {
					corner.set(drawn);
				}

				quad.pos(i, back.transformPosition(corner.mul((float) CLOSER)));
			}
		});

		return mesh;
	}
}
