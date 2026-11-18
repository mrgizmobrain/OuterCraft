package dev.outercraft.client.render;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Draws mobs, items and other players that are on neighbouring planet faces, where they physically
 * are: turned by a quarter turn and attached to the edge of the face the player is on.
 *
 * <p>The neighbouring faces' blocks are not drawn here: they are built into the game's own terrain
 * (see {@link dev.outercraft.client.render.seam.SeamMeshing}).
 */
public final class ForeignFaceRenderer {
	private static final double ENTITY_RANGE = 128;

	/** For tests and debugging: how many foreign entities the last frame drew. */
	public static volatile int foreignEntitiesDrawn;

	/** Called every frame while the game collects things to draw. */
	public void submit(LevelRenderContext context) {
		Minecraft minecraft = Minecraft.getInstance();
		ClientLevel level = minecraft.level;

		if (level == null || !UniverseDimension.is(level)) {
			return;
		}

		Vec3 camera = minecraft.gameRenderer.mainCamera().position();
		BodySpec body = Universe.layout().bodyAt((int) Math.floor(camera.x), (int) Math.floor(camera.z));

		if (body == null) {
			return;
		}

		CubeFace hereFace = PlotLayout.faceAt((int) Math.floor(camera.x));
		submitEntities(context, minecraft, level, body, hereFace, body.faceTransform(hereFace), camera);
	}

	private void submitEntities(LevelRenderContext context, Minecraft minecraft, ClientLevel level, BodySpec body, CubeFace hereFace, FaceTransform here, Vec3 camera) {
		PoseStack poseStack = context.poseStack();
		float partialTick = minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(true);
		Vector3d position = new Vector3d();
		Matrix4f rotation = new Matrix4f();
		int drawn = 0;

		for (Entity entity : level.entitiesForRendering()) {
			if (entity == minecraft.player || PlotLayout.bodyIndexAt(entity.getBlockX(), entity.getBlockZ()) != body.index()) {
				continue;
			}

			CubeFace thereFace = PlotLayout.faceAt(entity.getBlockX());

			if (thereFace == hereFace) {
				continue;
			}

			FaceTransform there = body.faceTransform(thereFace);
			Vec3 at = entity.getPosition(partialTick);
			there.plotToPlot(here, position.set(at.x, at.y, at.z), position);

			if (position.distanceSquared(camera.x, camera.y, camera.z) > ENTITY_RANGE * ENTITY_RANGE) {
				continue;
			}

			EntityRenderState state = minecraft.levelRenderer.entityRenderDispatcher().extractEntity(entity, partialTick);
			float[] m = there.rotationTo(here).toColumnMajor3x3();
			rotation.set(m[0], m[1], m[2], 0, m[3], m[4], m[5], 0, m[6], m[7], m[8], 0, 0, 0, 0, 1);

			poseStack.pushPose();
			poseStack.translate(position.x - camera.x, position.y - camera.y, position.z - camera.z);
			poseStack.mulPose(rotation);
			minecraft.levelRenderer.entityRenderDispatcher().submit(state, context.levelState().cameraRenderState, 0, 0, 0, poseStack, context.submitNodeCollector());
			poseStack.popPose();
			drawn++;
		}

		foreignEntitiesDrawn = drawn;
	}
}
