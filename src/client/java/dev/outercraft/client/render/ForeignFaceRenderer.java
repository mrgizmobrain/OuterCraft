package dev.outercraft.client.render;

import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import com.mojang.blaze3d.vertex.PoseStack;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.round.RoundThings;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * Draws mobs, items and other players that are in another frame of the body the camera is at, where
 * they physically are: on a neighboring planet face (turned by a quarter turn and attached to the edge
 * of the face the camera is on), in the space above the body or in its orbit (seen from its faces, and
 * its faces seen from there), or in an orbiting plot of it. Each is moved and turned from its frame
 * into the camera's through space at this moment, as the body has turned by now.
 *
 * <p>The neighboring faces' blocks are drawn with the game's own terrain (see {@link dev.outercraft.client.render.seam.FoldedFaces}),
 * chests and the like on them with the game's own ({@link dev.outercraft.client.render.seam.FoldedBlockEntities}).
 */
public final class ForeignFaceRenderer {
	/** How far off things in other frames are drawn; other players farther, so someone in orbit can be seen from the ground. */
	private static final double ENTITY_RANGE = 128, PLAYER_RANGE = 512;

	/** For tests and debugging: how many foreign entities the last frame drew, and how many of them were players. */
	public static volatile int foreignEntitiesDrawn, foreignPlayersDrawn;
	/** For tests: how many went into a shader pack's shadow map last. */
	public static volatile int foreignShadowsDrawn;

	private ForeignFaceRenderer() {
	}

	/** Called every frame while the game collects things to draw. */
	public static void submit(LevelRenderContext context) {
		submit(context.poseStack(), context.levelState().cameraRenderState, context.submitNodeCollector(), null);
	}

	/**
	 * The same into a shader pack's shadow map, about the same camera.
	 *
	 * @param casts what is near enough to shade anything in the picture
	 */
	public static void submitShadows(PoseStack poseStack, CameraRenderState cameraState, SubmitNodeCollector collector, Frustum casts) {
		submit(poseStack, cameraState, collector, casts);
	}

	private static void submit(PoseStack poseStack, CameraRenderState cameraState, SubmitNodeCollector collector, @Nullable Frustum casts) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;

		if (level == null || !UniverseDimension.is(level)) {
			return;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Frame here = ClientSystem.current().frameAt(camera.x, camera.y, camera.z);
		int drawn = 0, players = 0;

		if (here != null) {
			EntityRenderDispatcher dispatcher = minecraft.levelRenderer.entityRenderDispatcher();
			float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
			double t = UniverseClock.time(level) + partialTick;
			Matrix3d hereFromSpace = here.fromSpace(t, new Matrix3d()), turn = new Matrix3d(), thereFromSpace = new Matrix3d();
			Vector3d position = new Vector3d();
			Matrix4f rotation = new Matrix4f();
			RoundView round = RoundView.now(), sky = RoundView.sky();

			for (Entity entity : level.entitiesForRendering()) {
				if (entity == minecraft.player) {
					continue;
				}

				Frame there = ClientSystem.current().frameAt(entity.getX(), entity.getY(), entity.getZ());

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

				position.sub(camera.x, camera.y, camera.z);
				boolean onBall = round != null && !there.isPlot();

				if (casts != null) {
					Vector3d seenAt = onBall ? RoundThings.place(round, position) : position;
					double out = 2 * (entity.getBbWidth() + entity.getBbHeight()) + 2;

					if (!casts.isVisible(AABB.ofSize(camera.add(seenAt.x, seenAt.y, seenAt.z), out, out, out))) {
						continue;
					}
				}

				EntityRenderState state = dispatcher.extractEntity(entity, partialTick);
				// Its frame's axes into space's, then space's into the camera's frame's.
				there.fromSpace(t, thereFromSpace).transpose();
				hereFromSpace.mul(thereFromSpace, turn);
				rotation.set(ClientSky.toFloat(turn));

				if (onBall) {
					RoundThings.standing(round, poseStack, cameraState, position, () -> {
						poseStack.mulPose(rotation);
						dispatcher.submit(state, cameraState, 0, 0, 0, poseStack, collector);
					});
				} else {
					poseStack.pushPose();

					if (sky != null && there.isPlot()) {
						// What goes round the planet is seen from the camera's place on the ball, as all in the sky.
						Vec3 from = sky.skyCamera();
						Matrix3d turned = sky.skyTurn();
						turned.transform(position.add(camera.x - from.x, camera.y - from.y, camera.z - from.z));
						rotation.set(ClientSky.toFloat(turned.mul(turn)));
					}

					poseStack.translate(position.x, position.y, position.z);
					poseStack.mulPose(rotation);
					dispatcher.submit(state, cameraState, 0, 0, 0, poseStack, collector);
					poseStack.popPose();
				}

				drawn++;
				players += entity instanceof Player ? 1 : 0;
			}
		}

		if (casts != null) {
			foreignShadowsDrawn = drawn;
		} else {
			foreignEntitiesDrawn = drawn;
			foreignPlayersDrawn = players;
		}
	}
}
