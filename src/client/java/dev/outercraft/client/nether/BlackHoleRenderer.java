package dev.outercraft.client.nether;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.nether.BlackHole;
import dev.outercraft.nether.NetherGateways;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.nether.NetherLayers.Layer;

/**
 * Draws the galaxy's black hole in the Nether's band ({@link BlackHole}, Phase 7e): its shadow, black; round it the
 * thin bright ring of light that has gone round it, and the far side of its disk, bent up over and under the shadow
 * by its pull; its disk, a little tilted, hot white within and orange out to its edge, swirling, brighter on the side
 * coming toward the camera; two jets out of its poles; and a wide glow, to find it by from far off. Drawn from
 * whichever layer the camera is in, as gateways are. Within {@link BlackHoleLens#FADE_TO} and in front of the camera, its
 * shadow, ring and disk are left to its bending of light, which works them out exactly (2026-12-16); this draws them
 * fainter as that fades in, and its jets and glow always.
 */
public final class BlackHoleRenderer {
	/** How far off (across) it is drawn; and past how far it is drawn nearer, smaller, so as to stay within the view's depth. */
	private static final double REACH = 4096, NEAR = 480;
	/** How far its disk is tilted from lying across the band. */
	private static final float TILT = (float) BlackHole.TILT;
	private static final int SEGMENTS = 72, DISK_RINGS = 8, SHADOW_RINGS = 16, SHADOW_SEGMENTS = 28;
	private static final float JET = 240, JET_WIDTH = (float) BlackHole.JET_RADIUS;
	/**
	 * Its light, added to what is behind it, and its shadow, black: both without the Nether's haze (the game's plain
	 * colored shader), so that it is seen from far off through the thickest of it, as the stars are.
	 */
	private static final RenderPipeline GLOW_PIPELINE = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withLocation(OuterCraft.id("pipeline/black_hole_glow"))
			.withVertexShader("core/position_color")
			.withFragmentShader("core/position_color")
			.withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(new DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false))
			.withColorTargetState(new ColorTargetState(BlendFunction.LIGHTNING))
			.withCull(false)
			.build());
	private static final RenderPipeline SHADOW_PIPELINE = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION)
			.withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withLocation(OuterCraft.id("pipeline/black_hole_shadow"))
			.withVertexShader("core/position_color")
			.withFragmentShader("core/position_color")
			.withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(DepthStencilState.DEFAULT)
			.withColorTargetState(ColorTargetState.DEFAULT)
			.withCull(false)
			.build());
	private static final RenderType GLOW = RenderType.create("outercraft_black_hole_glow", RenderSetup.builder(GLOW_PIPELINE).sortOnUpload().createRenderSetup());
	private static final RenderType SHADOW = RenderType.create("outercraft_black_hole_shadow", RenderSetup.builder(SHADOW_PIPELINE).createRenderSetup());

	/** Its pipelines, for Iris to draw with the pack's programs (see IrisTargets). */
	public static RenderPipeline glowPipeline() {
		return GLOW_PIPELINE;
	}

	public static RenderPipeline shadowPipeline() {
		return SHADOW_PIPELINE;
	}

	/** For tests: whether it was drawn in the last frame, and how far it was (between the stars, as one sees it). */
	public static volatile boolean drawnLastFrame;
	public static volatile double distance = Double.NaN;

	private BlackHoleRenderer() {
	}

	public static void submit(LevelRenderContext context) {
		Minecraft minecraft = Minecraft.getInstance();
		drawnLastFrame = false;

		if (minecraft.level == null || !dev.outercraft.client.render.DistantBodies.knowsUniverse()) {
			return;
		}

		Vec3 camera = context.levelState().cameraRenderState.pos;
		double ticks = minecraft.level.getGameTime() + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		Vector3d offset;
		boolean turned;

		if (NetherLayers.is(minecraft.level)) {
			Vector3dc hole = NetherGateways.of(dev.outercraft.client.ClientSystem.current()).blackHole();
			Layer own = NetherLayers.layerAt(camera.z);
			Vector3d eye = NetherLayers.toSpace(own, camera.x, camera.y, camera.z, ticks, new Vector3d());
			distance = eye.distance(hole);

			if (Math.hypot(eye.x - hole.x(), eye.z - hole.z()) > REACH) {
				return;
			}

			Vector3d inMap = NetherLayers.toMap(own, hole.x(), hole.y(), hole.z(), ticks, new Vector3d());
			offset = inMap.sub(camera.x, camera.y, camera.z, new Vector3d());
			turned = NetherLayers.turned(Layer.BAND, own);
		} else if (dev.outercraft.universe.UniverseDimension.is(minecraft.level) && dev.outercraft.universe.Interstellar.isIn(camera.x, camera.y, camera.z)) {
			// Between the stars (see GalacticCenter): drawn as big as it looks from as far off as it is, in the Nether black
			// hole's measure (its horizon 6 blocks), so that it is drawn just as that one is.
			Vector3dc hole = dev.outercraft.universe.Interstellar.of(dev.outercraft.universe.Universe.layout()).blackHole();
			Vector3d toward = new Vector3d(hole).sub(camera.x, camera.y, camera.z);
			double seen = toward.length();
			double units = seen * BlackHole.HORIZON / dev.outercraft.universe.GalacticCenter.HORIZON;
			distance = seen;

			if (units > REACH || toward.lengthSquared() < 1e-12) {
				return;
			}

			offset = toward.normalize().mul(units);
			turned = false;
		} else {
			return;
		}

		double d = offset.length();
		// Far off, drawn as far as NEAR, as much smaller: the same in the view.
		float scale = d > NEAR ? (float) (NEAR / d) : 1;
		// Its bending of light, over the finished picture (see BlackHoleLens), which follows its disk there too, and draws
		// its shadow: as strongly as it bends, the disk drawn here is fainter, and once it bends fully, its shadow and the
		// ring drawn round it are left to it. (Not behind the camera, where it does not bend.)
		boolean ahead = new Vector3f(minecraft.gameRenderer.mainCamera().forwardVector()).dot((float) offset.x, (float) offset.y, (float) offset.z) > 0;
		float bent = ahead ? (float) BlackHoleLens.strength(d) : 0;
		BlackHoleLens.offset.set(offset);
		BlackHoleLens.drawnScale = scale;
		BlackHoleLens.wanted = true;
		BlackHoleLens.inNether = NetherLayers.is(minecraft.level);
		BlackHoleLens.turned = turned;
		BlackHoleLens.worldDistance = BlackHoleLens.inNether ? d : distance;

		PoseStack poseStack = context.poseStack();
		poseStack.pushPose();
		poseStack.translate(offset.x * scale, offset.y * scale, offset.z * scale);
		poseStack.scale(scale, scale, scale);

		if (turned) {
			poseStack.mulPose(new Matrix4f().scaling(1, -1, -1));
		}

		// The camera from the black hole, in its own axes (turned over with it, from the roof).
		Vector3f toward = new Vector3f((float) -offset.x, (float) -offset.y, (float) -offset.z);
		Vector3f cameraUp = new Vector3f(minecraft.gameRenderer.mainCamera().upVector());

		if (turned) {
			toward.set(toward.x, -toward.y, -toward.z);
			cameraUp.set(cameraUp.x, -cameraUp.y, -cameraUp.z);
		}

		float far = toward.length();
		float time = (float) (ticks % 1_000_000);
		// The disk's axes: across it, and its spin axis (the jets'), tilted about x.
		Vector3f e1 = new Vector3f(1, 0, 0), e2 = new Vector3f(0, (float) Math.sin(TILT), (float) Math.cos(TILT));
		Vector3f axis = new Vector3f(e2).cross(e1).normalize();
		// The disk's axes in the camera's map, for the bending (turned over with it, from the roof).
		BlackHoleLens.diskE1.set(e1);
		BlackHoleLens.diskE2.set(e2);

		if (turned) {
			BlackHoleLens.diskE1.mul(1, -1, -1);
			BlackHoleLens.diskE2.mul(1, -1, -1);
		}

		float shadow = (float) BlackHole.SHADOW;
		// Its shadow as big as it looks from this far off (asked for on 2026-12-16): light grazing its photon sphere
		// reaches the camera at sin(angle) = (SHADOW / far) sqrt(1 - HORIZON / far), as from a ball this big.
		float shadowBall = (float) (dev.outercraft.physics.LightBending.CRITICAL * BlackHole.HORIZON / 2
				* Math.sqrt(Math.max(0, 1 - BlackHole.HORIZON / Math.max(far, BlackHole.HORIZON))));

		if (far > shadow * 1.02f) {
			toward.div(far);
			Vector3f side = new Vector3f(cameraUp).cross(toward);

			if (side.lengthSquared() < 1e-6f) {
				side.set(1, 0, 0).cross(toward);
			}

			side.normalize();
			Vector3f up = new Vector3f(toward).cross(side);
			// Laid out across the view, in the plane of the shadow's outline as the camera sees it (see GatewayRenderer's Sight).
			float shrink = (float) Math.sqrt(1 - (shadow / far) * (shadow / far));
			Vector3f across = new Vector3f(side).mul(shrink), upAcross = new Vector3f(up).mul(shrink), nearer = new Vector3f(toward).mul(shadow * shadow / far);
			// Where the disk's spin axis points across the view: its far side's bent image is above and below the shadow that way.
			float axisAngle = (float) Math.atan2(axis.dot(up), axis.dot(side));

			if (bent < 1) {
				context.submitNodeCollector().submitCustomGeometry(poseStack, SHADOW, (pose, buffer) -> sphere(pose, buffer, shadowBall));
			}

			context.submitNodeCollector().submitCustomGeometry(poseStack, GLOW, (pose, buffer) -> {
				if (bent < 1) {
					disk(pose, buffer, e1, e2, toward, time, 1 - bent);
					rings(pose, buffer, across, upAcross, nearer, shadow, axisAngle, time, 1 - bent);
				}

				jets(pose, buffer, axis, toward);
				halo(pose, buffer, across, upAcross, nearer);
			});
		}

		poseStack.popPose();
		drawnLastFrame = true;
	}

	/** The shadow: a black ball. */
	private static void sphere(PoseStack.Pose pose, VertexConsumer buffer, float radius) {
		for (int ring = 0; ring < SHADOW_RINGS; ring++) {
			double a0 = Math.PI * ring / SHADOW_RINGS, a1 = Math.PI * (ring + 1) / SHADOW_RINGS;

			for (int segment = 0; segment < SHADOW_SEGMENTS; segment++) {
				double b0 = 2 * Math.PI * segment / SHADOW_SEGMENTS, b1 = 2 * Math.PI * (segment + 1) / SHADOW_SEGMENTS;
				black(pose, buffer, radius, a0, b0);
				black(pose, buffer, radius, a1, b0);
				black(pose, buffer, radius, a1, b1);
				black(pose, buffer, radius, a0, b1);
			}
		}
	}

	private static void black(PoseStack.Pose pose, VertexConsumer buffer, float radius, double polar, double around) {
		float nx = (float) (Math.sin(polar) * Math.cos(around)), ny = (float) Math.cos(polar), nz = (float) (Math.sin(polar) * Math.sin(around));
		buffer.addVertex(pose, nx * radius, ny * radius, nz * radius).setColor(0xFF000000);
	}

	/** The disk: hot white within, orange to red out to its edge, in swirling streaks, brighter on the side coming toward the camera. */
	private static void disk(PoseStack.Pose pose, VertexConsumer buffer, Vector3f e1, Vector3f e2, Vector3f toward, float time, float strength) {
		float inner = (float) BlackHole.DISK_INNER, outer = (float) BlackHole.DISK_OUTER;

		for (int ring = 0; ring < DISK_RINGS; ring++) {
			float r0 = inner + (outer - inner) * ring / DISK_RINGS, r1 = inner + (outer - inner) * (ring + 1) / DISK_RINGS;

			for (int i = 0; i < SEGMENTS; i++) {
				float a0 = (float) (2 * Math.PI * i / SEGMENTS), a1 = (float) (2 * Math.PI * (i + 1) / SEGMENTS);
				int c00 = diskColor(r0, a0, e1, e2, toward, time, strength), c01 = diskColor(r0, a1, e1, e2, toward, time, strength);
				int c10 = diskColor(r1, a0, e1, e2, toward, time, strength), c11 = diskColor(r1, a1, e1, e2, toward, time, strength);
				Vector3f p00 = onDisk(e1, e2, r0, a0), p01 = onDisk(e1, e2, r0, a1), p10 = onDisk(e1, e2, r1, a0), p11 = onDisk(e1, e2, r1, a1);
				quad(buffer, pose, p00, c00, p10, c10, p11, c11, p01, c01);
			}
		}
	}

	private static Vector3f onDisk(Vector3f e1, Vector3f e2, float r, float a) {
		return new Vector3f(e1).mul(r * (float) Math.cos(a)).add(new Vector3f(e2).mul(r * (float) Math.sin(a)));
	}

	private static int diskColor(float r, float a, Vector3f e1, Vector3f e2, Vector3f toward, float time, float strength) {
		float inner = (float) BlackHole.DISK_INNER, outer = (float) BlackHole.DISK_OUTER;
		float s = (r - inner) / (outer - inner);
		// Faster within: the streaks wind round as they go.
		float swirl = (float) Math.sin(6 * a + 9 * s - time * 0.08f * (float) Math.pow(inner / r, 1.5));
		float bright = (float) Math.pow(1 - s, 1.3) * (0.78f + 0.22f * swirl);
		// Coming toward the camera on one side, going away on the other.
		Vector3f moving = new Vector3f(e1).mul(-(float) Math.sin(a)).add(new Vector3f(e2).mul((float) Math.cos(a)));
		bright *= Math.max(0.25f, 1 + 0.65f * moving.dot(toward) / Math.max(1e-3f, toward.length()));
		Vector3f hot = new Vector3f(1, 0.95f, 0.85f).lerp(new Vector3f(1, 0.42f, 0.08f), Math.min(1, s * 1.3f));
		return ARGB.colorFromFloat(Math.min(1, 0.95f * bright) * strength, hot.x, hot.y, hot.z);
	}

	/**
	 * Across the view round the shadow: the thin ring of light that has gone round it, and the far side of the disk bent
	 * up over and under it (brightest along the disk's spin axis as seen).
	 */
	private static void rings(PoseStack.Pose pose, VertexConsumer buffer, Vector3f side, Vector3f up, Vector3f nearer, float shadow, float axisAngle, float time, float strength) {
		// Only the thin ring of light gone round it: the far side of the disk is bent up round the shadow by its bending of light (see BlackHoleLens).
		float[] at = {1.0f, 1.05f, 1.12f, 1.22f};
		float[] alpha = {0.95f, 0.75f, 0.4f, 0};

		for (int k = 0; k + 1 < at.length; k++) {
			for (int i = 0; i < SEGMENTS; i++) {
				float a0 = (float) (2 * Math.PI * i / SEGMENTS), a1 = (float) (2 * Math.PI * (i + 1) / SEGMENTS);
				int c00 = ringColor(k, alpha[k] * strength, a0, axisAngle, time), c01 = ringColor(k, alpha[k] * strength, a1, axisAngle, time);
				int c10 = ringColor(k + 1, alpha[k + 1] * strength, a0, axisAngle, time), c11 = ringColor(k + 1, alpha[k + 1] * strength, a1, axisAngle, time);
				quad(buffer, pose, across(side, up, nearer, at[k] * shadow, a0), c00, across(side, up, nearer, at[k + 1] * shadow, a0), c10,
						across(side, up, nearer, at[k + 1] * shadow, a1), c11, across(side, up, nearer, at[k] * shadow, a1), c01);
			}
		}
	}

	private static int ringColor(int k, float alpha, float a, float axisAngle, float time) {
		// The innermost, the light gone round, is even all round; out from it, the disk's bent image, along its axis.
		float along = Math.abs((float) Math.cos(a - axisAngle));
		float bent = k <= 1 ? 1 : 0.25f + 0.75f * along * along;
		float flicker = 0.9f + 0.1f * (float) Math.sin(5 * a + time * 0.05f);
		Vector3f color = new Vector3f(1, 0.9f, 0.75f).lerp(new Vector3f(1, 0.5f, 0.12f), Math.min(1, k / 3f));
		return ARGB.colorFromFloat(alpha * bent * flicker, color.x, color.y, color.z);
	}

	private static Vector3f across(Vector3f side, Vector3f up, Vector3f nearer, float r, float a) {
		return new Vector3f(nearer).add(new Vector3f(side).mul(r * (float) Math.cos(a))).add(new Vector3f(up).mul(r * (float) Math.sin(a)));
	}

	/** Two thin jets of blue-white out of its poles, fading out along their length. */
	private static void jets(PoseStack.Pose pose, VertexConsumer buffer, Vector3f axis, Vector3f toward) {
		// Their width across the line of sight.
		Vector3f width = new Vector3f(axis).cross(toward);

		if (width.lengthSquared() < 1e-6f) {
			return;
		}

		width.normalize();
		int bright = ARGB.colorFromFloat(0.7f, 0.7f, 0.8f, 1), none = ARGB.colorFromFloat(0, 0.6f, 0.7f, 1);

		for (int way = -1; way <= 1; way += 2) {
			Vector3f base = new Vector3f(axis).mul(way * (float) BlackHole.SHADOW * 0.8f), tip = new Vector3f(axis).mul(way * JET);
			Vector3f w0 = new Vector3f(width).mul(JET_WIDTH * 0.4f), w1 = new Vector3f(width).mul(JET_WIDTH * 2.5f);
			quad(buffer, pose, new Vector3f(base).sub(w0), none, new Vector3f(base), bright, new Vector3f(tip), none, new Vector3f(tip).sub(w1), none);
			quad(buffer, pose, new Vector3f(base), bright, new Vector3f(base).add(w0), none, new Vector3f(tip).add(w1), none, new Vector3f(tip), none);
		}
	}

	/** A wide, faint glow round it all, to see it by from far off. */
	private static void halo(PoseStack.Pose pose, VertexConsumer buffer, Vector3f side, Vector3f up, Vector3f nearer) {
		float[] at = {(float) BlackHole.SHADOW, (float) BlackHole.DISK_OUTER * 1.3f, (float) BlackHole.DISK_OUTER * 4};
		float[] alpha = {0.18f, 0.12f, 0};

		for (int k = 0; k + 1 < at.length; k++) {
			int in = ARGB.colorFromFloat(alpha[k], 1, 0.55f, 0.2f), out = ARGB.colorFromFloat(alpha[k + 1], 1, 0.55f, 0.2f);

			for (int i = 0; i < SEGMENTS / 2; i++) {
				float a0 = (float) (4 * Math.PI * i / SEGMENTS), a1 = (float) (4 * Math.PI * (i + 1) / SEGMENTS);
				quad(buffer, pose, across(side, up, nearer, at[k], a0), in, across(side, up, nearer, at[k + 1], a0), out, across(side, up, nearer, at[k + 1], a1), out,
						across(side, up, nearer, at[k], a1), in);
			}
		}
	}

	/** A quad of the glow, both ways round. */
	private static void quad(VertexConsumer buffer, PoseStack.Pose pose, Vector3f p0, int c0, Vector3f p1, int c1, Vector3f p2, int c2, Vector3f p3, int c3) {
		buffer.addVertex(pose, p0.x, p0.y, p0.z).setColor(c0);
		buffer.addVertex(pose, p1.x, p1.y, p1.z).setColor(c1);
		buffer.addVertex(pose, p2.x, p2.y, p2.z).setColor(c2);
		buffer.addVertex(pose, p3.x, p3.y, p3.z).setColor(c3);
		buffer.addVertex(pose, p3.x, p3.y, p3.z).setColor(c3);
		buffer.addVertex(pose, p2.x, p2.y, p2.z).setColor(c2);
		buffer.addVertex(pose, p1.x, p1.y, p1.z).setColor(c1);
		buffer.addVertex(pose, p0.x, p0.y, p0.z).setColor(c0);
	}
}
