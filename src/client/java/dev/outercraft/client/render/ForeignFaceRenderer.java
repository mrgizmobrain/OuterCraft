package dev.outercraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix3d;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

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
 * <p>The neighboring faces' blocks are not drawn here: they are built into the game's own terrain
 * (see {@link dev.outercraft.client.render.seam.SeamMeshing}).
 */
public final class ForeignFaceRenderer {
	/** How far off things in other frames are drawn; other players farther, so someone in orbit can be seen from the ground. */
	private static final double ENTITY_RANGE = 128, PLAYER_RANGE = 512;

	/** For tests and debugging: how many foreign entities the last frame drew, and how many of them were players. */
	public static volatile int foreignEntitiesDrawn, foreignPlayersDrawn;

	/** Called every frame while the game collects things to draw. */
	public void submit(LevelRenderContext context) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;

		if (level == null || !UniverseDimension.is(level)) {
			return;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		Frame here = Universe.layout().frameAt(camera.x, camera.z);

		if (here == null) {
			foreignEntitiesDrawn = foreignPlayersDrawn = 0;
			return;
		}

		submitEntities(context, minecraft, level, here, camera);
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

			Frame there = Universe.layout().frameAt(entity.getX(), entity.getZ());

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
}
