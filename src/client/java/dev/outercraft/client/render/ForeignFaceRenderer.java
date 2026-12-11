package dev.outercraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * Draws mobs, items and other players that are in another frame of the body the camera is at, where
 * they physically are: on a neighboring planet face (turned by a quarter turn and attached to the edge
 * of the face the camera is on), in the space above the body or in its orbit (seen from its faces, and
 * its faces seen from there), or in an orbiting plot of it. Each is moved and turned from its frame
 * into the camera's through space at this moment, as the body has turned by now.
 *
 * <p>Chests and other block entities on a neighboring face are drawn here too ({@link #submitBlockEntities}).
 * The neighboring faces' blocks are not: they are built into the game's own terrain
 * (see {@link dev.outercraft.client.render.seam.SeamMeshing}).
 */
public final class ForeignFaceRenderer {
	/** How far off things in other frames are drawn; other players farther, so someone in orbit can be seen from the ground. */
	private static final double ENTITY_RANGE = 128, PLAYER_RANGE = 512;
	/** How far off chests and the like on a neighboring face are drawn (the game draws its own to 64). */
	private static final double BLOCK_ENTITY_RANGE = 64;

	/** For tests and debugging: how many foreign entities the last frame drew, and how many of them were players. */
	public static volatile int foreignEntitiesDrawn, foreignPlayersDrawn;
	/** For tests and debugging: how many chests and the like on neighboring faces the last frame drew. */
	public static volatile int foreignBlockEntitiesDrawn;

	/** Called every frame while the game collects things to draw. */
	public void submit(LevelRenderContext context) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;

		if (level == null || !UniverseDimension.is(level)) {
			return;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Frame here = dev.outercraft.client.ClientSystem.current().frameAt(camera.x, camera.y, camera.z);

		if (here == null) {
			foreignEntitiesDrawn = foreignPlayersDrawn = foreignBlockEntitiesDrawn = 0;
			return;
		}

		submitEntities(context, minecraft, level, here, camera);
		submitBlockEntities(context, minecraft, level, here, camera);
	}

	private void submitEntities(LevelRenderContext context, Minecraft minecraft, ClientLevel level, Frame here, Vec3 camera) {
		PoseStack poseStack = context.poseStack();
		float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		double t = UniverseClock.time(level) + partialTick;
		Matrix3d hereFromSpace = here.fromSpace(t, new Matrix3d()), turn = new Matrix3d(), thereFromSpace = new Matrix3d();
		Vector3d position = new Vector3d();
		Matrix4f rotation = new Matrix4f();
		int drawn = 0, players = 0;

		for (Entity entity : level.entitiesForRendering()) {
			if (entity == minecraft.player) {
				continue;
			}

			Frame there = dev.outercraft.client.ClientSystem.current().frameAt(entity.getX(), entity.getY(), entity.getZ());

			if (there == null || there.body() != here.body() || there.id() == here.id()) {
				continue;
			}

			// Out of its frame into space, and from space into the camera's frame.
			Vec3 at = entity.getPosition(partialTick);
			here.spaceToPlot(there.plotToSpace(position.set(at.x, at.y, at.z), t, position), t, position);
			double range = entity instanceof Player ? PLAYER_RANGE : ENTITY_RANGE;

			if (position.distanceSquared(camera.x, camera.y, camera.z) > range * range) {
				continue;
			}

			EntityRenderState state = minecraft.levelRenderer.entityRenderDispatcher().extractEntity(entity, partialTick);
			// Its frame's axes into space's, then space's into the camera's frame's.
			there.fromSpace(t, thereFromSpace).transpose();
			hereFromSpace.mul(thereFromSpace, turn);
			rotation.set(ClientSky.toFloat(turn));

			poseStack.pushPose();
			poseStack.translate(position.x - camera.x, position.y - camera.y, position.z - camera.z);
			poseStack.mulPose(rotation);
			minecraft.levelRenderer.entityRenderDispatcher().submit(state, context.levelState().cameraRenderState, 0, 0, 0, poseStack, context.submitNodeCollector());
			poseStack.popPose();
			drawn++;
			players += entity instanceof Player ? 1 : 0;
		}

		foreignEntitiesDrawn = drawn;
		foreignPlayersDrawn = players;
	}

	/**
	 * Chests, signs, banners and the other blocks the game draws as block entities, standing on a
	 * neighboring face of the body the camera is on. The edge's cells are built into the camera's face's
	 * terrain from their owner's blocks ({@link dev.outercraft.client.render.seam.SeamMeshing}), but only
	 * block models: these have none, and would be missing there. Each is drawn from its own face's map,
	 * where it is lit and opens, turned into place.
	 */
	@SuppressWarnings({"unchecked", "rawtypes"})
	private void submitBlockEntities(LevelRenderContext context, Minecraft minecraft, ClientLevel level, Frame here, Vec3 camera) {
		int drawn = 0;

		if (!here.isFace()) {
			foreignBlockEntitiesDrawn = 0;
			return;
		}

		PoseStack poseStack = context.poseStack();
		float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		double t = UniverseClock.time(level) + partialTick;
		BlockEntityRenderDispatcher dispatcher = minecraft.levelRenderer.blockEntityRenderDispatcher();
		BodySpec body = here.body();
		Matrix3d hereFromSpace = here.fromSpace(t, new Matrix3d()), turn = new Matrix3d(), thereFromSpace = new Matrix3d();
		Matrix4f rotation = new Matrix4f();
		Vector3d seen = new Vector3d(), middle = new Vector3d();

		for (CubeFace face : CubeFace.ALL) {
			if (face == here.face() || face == here.face().opposite()) {
				continue;
			}

			Frame there = new Frame(body, face);
			FaceTransform map = there.transform();
			// The camera as seen in that face's map, and the chunks round it there.
			here.transform().plotToPlot(map, seen.set(camera.x, camera.y, camera.z), seen);
			Vec3 cameraThere = new Vec3(seen.x, seen.y, seen.z);
			there.fromSpace(t, thereFromSpace).transpose();
			hereFromSpace.mul(thereFromSpace, turn);
			rotation.set(ClientSky.toFloat(turn));

			for (int cx = (int) Math.floor((seen.x - BLOCK_ENTITY_RANGE) / 16); cx <= (int) Math.floor((seen.x + BLOCK_ENTITY_RANGE) / 16); cx++) {
				for (int cz = (int) Math.floor((seen.z - BLOCK_ENTITY_RANGE) / 16); cz <= (int) Math.floor((seen.z + BLOCK_ENTITY_RANGE) / 16); cz++) {
					LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);

					if (chunk == null) {
						continue;
					}

					for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
						BlockPos pos = blockEntity.getBlockPos();

						if (!map.ownsPlotCell(pos.getX(), pos.getY(), pos.getZ()) || !Vec3.atCenterOf(pos).closerThan(cameraThere, BLOCK_ENTITY_RANGE)
								|| !blockEntity.getType().isValid(blockEntity.getBlockState())) {
							continue;
						}

						BlockEntityRenderer renderer = dispatcher.getRenderer(blockEntity);

						if (renderer == null) {
							continue;
						}

						BlockEntityRenderState state = renderer.createRenderState();
						renderer.extractRenderState(blockEntity, state, partialTick, cameraThere, null);
						// Its middle out of its face's map into the camera's, and turned about it.
						map.plotToPlot(here.transform(), middle.set(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5), middle);
						poseStack.pushPose();
						poseStack.translate(middle.x - camera.x, middle.y - camera.y, middle.z - camera.z);
						poseStack.mulPose(rotation);
						poseStack.translate(-0.5, -0.5, -0.5);
						dispatcher.submit(state, poseStack, context.submitNodeCollector(), context.levelState().cameraRenderState);
						poseStack.popPose();
						drawn++;
					}
				}
			}
		}

		foreignBlockEntitiesDrawn = drawn;
	}
}
