package dev.outercraft.client.nether;

import com.mojang.blaze3d.vertex.PoseStack;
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

import dev.outercraft.nether.NetherLayers;
import dev.outercraft.nether.NetherLayers.Layer;

/**
 * Draws the mobs, items, players, chests and other block entities that are in another layer of the Nether
 * than the camera (Phase 7d), where they are seen: each from its own layer's map into the camera's, through
 * the layers' slide at this moment of the frame, turned over if one of the two is the roof. The other
 * layers' blocks are drawn by {@link dev.outercraft.client.compat.sodium.FoldedSodium}.
 */
public final class NetherLayerThings {
	/** How far off things in other layers are drawn; players farther. */
	private static final double ENTITY_RANGE = 128, PLAYER_RANGE = 512, BLOCK_ENTITY_RANGE = 64;
	/** The roof's half turn about x. */
	private static final Matrix4f HALF_TURN = new Matrix4f().rotationX((float) Math.PI);

	/** For tests: how many entities and block entities in other layers the last frame drew. */
	public static volatile int entitiesDrawn, blockEntitiesDrawn;

	private NetherLayerThings() {
	}

	/** Called every frame while the game collects things to draw. */
	public static void submit(LevelRenderContext context) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;

		if (level == null || !NetherLayers.is(level)) {
			return;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Layer own = NetherLayers.layerAt(camera.z);
		float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		double ticks = level.getGameTime() + partialTick;
		entitiesDrawn = entities(context, minecraft, level, own, camera, partialTick, ticks);
		blockEntitiesDrawn = blockEntities(context, minecraft, level, own, camera, partialTick, ticks);
	}

	private static int entities(LevelRenderContext context, Minecraft minecraft, ClientLevel level, Layer own, Vec3 camera, float partialTick, double ticks) {
		PoseStack poseStack = context.poseStack();
		Vector3d at = new Vector3d();
		int drawn = 0;

		for (Entity entity : level.entitiesForRendering()) {
			Layer there = NetherLayers.layerAt(entity.getZ());

			if (there == own || entity == minecraft.player) {
				continue;
			}

			Vec3 position = entity.getPosition(partialTick);
			NetherLayers.between(there, own, position.x, position.y, position.z, ticks, at);
			double range = entity instanceof Player ? PLAYER_RANGE : ENTITY_RANGE;

			if (at.distanceSquared(camera.x, camera.y, camera.z) > range * range) {
				continue;
			}

			EntityRenderState state = minecraft.levelRenderer.entityRenderDispatcher().extractEntity(entity, partialTick);
			poseStack.pushPose();
			poseStack.translate(at.x - camera.x, at.y - camera.y, at.z - camera.z);

			if (NetherLayers.turned(there, own)) {
				poseStack.mulPose(HALF_TURN);
			}

			minecraft.levelRenderer.entityRenderDispatcher().submit(state, context.levelState().cameraRenderState, 0, 0, 0, poseStack, context.submitNodeCollector());
			poseStack.popPose();
			drawn++;
		}

		return drawn;
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static int blockEntities(LevelRenderContext context, Minecraft minecraft, ClientLevel level, Layer own, Vec3 camera, float partialTick, double ticks) {
		PoseStack poseStack = context.poseStack();
		BlockEntityRenderDispatcher dispatcher = minecraft.levelRenderer.blockEntityRenderDispatcher();
		Vector3d seen = new Vector3d(), middle = new Vector3d();
		int drawn = 0;

		for (Layer there : Layer.values()) {
			if (there == own) {
				continue;
			}

			// The camera as seen in that layer's map, and the chunks round it there.
			NetherLayers.between(own, there, camera.x, camera.y, camera.z, ticks, seen);
			Vec3 cameraThere = new Vec3(seen.x, seen.y, seen.z);
			boolean turned = NetherLayers.turned(there, own);

			for (int cx = (int) Math.floor((seen.x - BLOCK_ENTITY_RANGE) / 16); cx <= (int) Math.floor((seen.x + BLOCK_ENTITY_RANGE) / 16); cx++) {
				for (int cz = (int) Math.floor((seen.z - BLOCK_ENTITY_RANGE) / 16); cz <= (int) Math.floor((seen.z + BLOCK_ENTITY_RANGE) / 16); cz++) {
					LevelChunk chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);

					if (chunk == null) {
						continue;
					}

					for (BlockEntity blockEntity : chunk.getBlockEntities().values()) {
						BlockPos pos = blockEntity.getBlockPos();

						if (NetherLayers.layerAt(pos.getZ() + 0.5) != there || !Vec3.atCenterOf(pos).closerThan(cameraThere, BLOCK_ENTITY_RANGE)
								|| !blockEntity.getType().isValid(blockEntity.getBlockState())) {
							continue;
						}

						BlockEntityRenderer renderer = dispatcher.getRenderer(blockEntity);

						if (renderer == null) {
							continue;
						}

						BlockEntityRenderState state = renderer.createRenderState();
						renderer.extractRenderState(blockEntity, state, partialTick, cameraThere, null);
						// Its middle out of its layer's map into the camera's, and turned about it.
						NetherLayers.between(there, own, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, ticks, middle);
						poseStack.pushPose();
						poseStack.translate(middle.x - camera.x, middle.y - camera.y, middle.z - camera.z);

						if (turned) {
							poseStack.mulPose(HALF_TURN);
						}

						poseStack.translate(-0.5, -0.5, -0.5);
						dispatcher.submit(state, poseStack, context.submitNodeCollector(), context.levelState().cameraRenderState);
						poseStack.popPose();
						drawn++;
					}
				}
			}
		}

		return drawn;
	}
}
