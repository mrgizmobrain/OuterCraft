package dev.outercraft.client.nether;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.VertexConsumer;
import org.joml.Vector3d;
import org.joml.Vector3f;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.data.AtlasIds;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.nether.NetherGateways;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.nether.NetherLayers.Layer;
import dev.outercraft.universe.Universe;

/**
 * Draws the stars' gateways in the Nether's band ({@link NetherGateways}): each a sphere of the Nether
 * portal's swirl, in a corona of its star's color, on a beam of that color across the band from the floor
 * to the roof. Drawn from whichever layer the camera is in, as far as it has slid and turned, and full
 * bright, through the haze, so that they are landmarks from afar.
 */
public final class GatewayRenderer {
	/** How far off (across, in the band) gateways are drawn, and their beams. */
	private static final double REACH = 640;
	private static final boolean IRIS = net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("iris");
	private static final Identifier PORTAL = Identifier.withDefaultNamespace("block/nether_portal");
	/** A plain white block, for the glow drawn with the sphere (its color is the vertices'). */
	private static final Identifier WHITE = Identifier.withDefaultNamespace("block/snow");
	private static final int RINGS = 12, SEGMENTS = 20, CORONA_SEGMENTS = 28;
	/** The corona's reach, in gateway radii. */
	private static final float CORONA = 5f;
	/** Segments along each of a gateway's flares, and their thickness (in its radii). */
	private static final int FLARE_SEGMENTS = 14;
	private static final float FLARE_WIDTH = 0.3f;

	/**
	 * The corona's and flares' glow: lightning's, added to what is behind it, but without writing depth. Its quads are
	 * sorted, so with depth written a flare's clear edge drawn first kept the corona behind it from being drawn,
	 * leaving dark wedges about the sphere's edge.
	 */
	private static final RenderPipeline GLOW_PIPELINE = RenderPipelines.register(RenderPipeline.builder(RenderPipelines.MATRICES_FOG_SNIPPET)
			.withLocation(OuterCraft.id("pipeline/gateway_glow"))
			.withVertexShader("core/rendertype_lightning")
			.withFragmentShader("core/rendertype_lightning")
			.withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.QUADS)
			.withDepthStencilState(new DepthStencilState(DepthStencilState.DEFAULT.depthTest(), false))
			.withColorTargetState(new ColorTargetState(BlendFunction.LIGHTNING))
			.build());
	/** The glow's pipeline, for Iris to draw with the pack's lightning program (see IrisTargets). */
	public static RenderPipeline glowPipeline() {
		return GLOW_PIPELINE;
	}

	private static final RenderType GLOW = RenderType.create("outercraft_gateway_glow", RenderSetup.builder(GLOW_PIPELINE).sortOnUpload().createRenderSetup());

	/** For tests: gateways drawn in the last frame, and the nearest one's system and distance. */
	public static volatile int drawnLastFrame;
	public static volatile int nearest = -1;
	public static volatile double nearestDistance = Double.NaN;

	private GatewayRenderer() {
	}

	public static void submit(LevelRenderContext context) {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.level == null || !NetherLayers.is(minecraft.level) || !dev.outercraft.client.render.DistantBodies.knowsUniverse()) {
			return;
		}

		Universe universe = dev.outercraft.client.ClientSystem.current();
		NetherGateways gateways = NetherGateways.of(universe);
		Vec3 camera = context.levelState().cameraRenderState.pos;
		double ticks = minecraft.level.getGameTime() + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		Layer own = NetherLayers.layerAt(camera.z);
		Vector3d eye = NetherLayers.toSpace(own, camera.x, camera.y, camera.z, ticks, new Vector3d());
		TextureAtlas atlas = minecraft.getAtlasManager().getAtlasOrThrow(AtlasIds.BLOCKS);
		TextureAtlasSprite portal = atlas.getSprite(PORTAL);
		TextureAtlasSprite white = atlas.getSprite(WHITE);
		PoseStack poseStack = context.poseStack();
		Vector3d place = new Vector3d(), inMap = new Vector3d(), bottom = new Vector3d();
		float time = (float) (ticks % 40_000);
		int[] drawn = {0};
		double[] closest = {Double.MAX_VALUE};
		int[] closestSystem = {-1};

		gateways.near(eye.x, eye.z, REACH, system -> {
			gateways.place(system, place);
			double distance = place.distance(eye);

			if (distance < closest[0]) {
				closest[0] = distance;
				closestSystem[0] = system;
			}

			NetherLayers.toMap(own, place.x, place.y, place.z, ticks, inMap);
			float radius = (float) gateways.radius(system);
			Vector3f tint = gateways.color(system);
			int color = ARGB.colorFromFloat(1, tint.x, tint.y, tint.z);

			poseStack.pushPose();
			poseStack.translate(inMap.x - camera.x, inMap.y - camera.y, inMap.z - camera.z);

			// Upside down from the roof (a half turn about x).
			if (NetherLayers.turned(Layer.BAND, own)) {
				poseStack.mulPose(new org.joml.Matrix4f().scaling(1, -1, -1));
			}

			Sight sight = Sight.of(camera, inMap, radius, NetherLayers.turned(Layer.BAND, own));
			// The sphere, and over it the corona's middle, drawn with it: drawn apart, a shader pack may draw the sphere
			// over the glow, leaving it dark.
			context.submitNodeCollector().submitCustomGeometry(poseStack, RenderTypes.entityTranslucentEmissive(TextureAtlas.LOCATION_BLOCKS), (pose, buffer) -> {
				sphere(pose, buffer, radius, portal);

				if (sight != null) {
					overSphere(pose, buffer, radius, tint, sight, white);
				}
			});

			if (sight != null) {
				context.submitNodeCollector().submitCustomGeometry(poseStack, GLOW, (pose, buffer) -> corona(pose, buffer, radius, tint, sight));
				// Its flares, as its star's (see StarFlares), each gateway's from its star's seed.
				dev.outercraft.client.render.StarFlares.Loop[] loops = dev.outercraft.client.render.StarFlares.at(0x5EED_6A7EL + system * 0x9E3779B97F4A7C15L, ticks);
				context.submitNodeCollector().submitCustomGeometry(poseStack, GLOW, (pose, buffer) -> flares(pose, buffer, radius, tint, loops, sight));
			}

			// The beam, from the band's bottom to its top through the gateway.
			poseStack.pushPose();
			poseStack.translate(-0.5, NetherLayers.FLOOR_TOP - place.y, -0.5);
			float scale = Math.max(1, radius / 3);
			BeaconRenderer.submitBeaconBeam(poseStack, context.submitNodeCollector(), BeaconRenderer.BEAM_LOCATION, 1, time, 0,
					NetherLayers.ROOF_BOTTOM - NetherLayers.FLOOR_TOP, color, 0.2f * scale, 0.25f * scale);
			poseStack.popPose();
			poseStack.popPose();
			drawn[0]++;
		});

		drawnLastFrame = drawn[0];
		nearest = closestSystem[0];
		nearestDistance = closestSystem[0] < 0 ? Double.NaN : closest[0];
	}

	/** A sphere covered in the portal's swirl, each of its quads showing the whole of it. */
	private static void sphere(PoseStack.Pose pose, VertexConsumer buffer, float radius, TextureAtlasSprite sprite) {
		for (int ring = 0; ring < RINGS; ring++) {
			double a0 = Math.PI * ring / RINGS, a1 = Math.PI * (ring + 1) / RINGS;

			for (int segment = 0; segment < SEGMENTS; segment++) {
				double b0 = 2 * Math.PI * segment / SEGMENTS, b1 = 2 * Math.PI * (segment + 1) / SEGMENTS;
				vertex(pose, buffer, radius, a0, b0, sprite.getU0(), sprite.getV0());
				vertex(pose, buffer, radius, a1, b0, sprite.getU0(), sprite.getV1());
				vertex(pose, buffer, radius, a1, b1, sprite.getU1(), sprite.getV1());
				vertex(pose, buffer, radius, a0, b1, sprite.getU1(), sprite.getV0());
			}
		}
	}

	private static void vertex(PoseStack.Pose pose, VertexConsumer buffer, float radius, double polar, double around, float u, float v) {
		float nx = (float) (Math.sin(polar) * Math.cos(around)), ny = (float) Math.cos(polar), nz = (float) (Math.sin(polar) * Math.sin(around));
		buffer.addVertex(pose, nx * radius, ny * radius, nz * radius).setColor(0xE0FFFFFF).setUv(u, v).setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xF000F0)
				.setNormal(pose, nx, ny, nz);
	}

	/**
	 * How the camera sees a gateway, in its own axes (turned over with it, from the roof): toward the camera, and two
	 * axes across the line of sight. Laid out from {@code nearer} along {@code side} and {@code up}, a point at a
	 * gateway's radius from the middle is on the sphere's outline as the camera sees it: the circle where its sight
	 * lines graze the sphere, nearer than its middle and a little smaller (so the glow and flares, flat across the
	 * view, meet the sphere's edge however near or off to one side it is).
	 */
	private record Sight(Vector3f toward, Vector3f side, Vector3f up, Vector3f nearer, float distance, boolean turned) {
		static Sight of(Vec3 camera, Vector3d center, float radius, boolean turned) {
			Vector3f toward = new Vector3f((float) (camera.x - center.x), (float) (camera.y - center.y), (float) (camera.z - center.z));
			float distance = toward.length();

			// Inside it, or all but: nothing to see round it.
			if (distance <= radius * 1.05f) {
				return null;
			}

			toward.div(distance);
			Vector3f cameraUp = new Vector3f(Minecraft.getInstance().gameRenderer.mainCamera().upVector());

			if (turned) {
				toward.set(toward.x, -toward.y, -toward.z);
				cameraUp.set(cameraUp.x, -cameraUp.y, -cameraUp.z);
			}

			Vector3f side = new Vector3f(cameraUp).cross(toward);

			if (side.lengthSquared() < 1e-6f) {
				side.set(1, 0, 0).cross(toward);
			}

			side.normalize();
			Vector3f up = new Vector3f(toward).cross(side);
			float shrink = (float) Math.sqrt(1 - (radius / distance) * (radius / distance));
			return new Sight(toward, side.mul(shrink), up.mul(shrink), new Vector3f(toward).mul(radius * radius / distance), distance, turned);
		}
	}

	/** A glow round the sphere, from its edge out, its star's color fading out. */
	private static void corona(PoseStack.Pose pose, VertexConsumer buffer, float radius, Vector3f tint, Sight sight) {
		// Brightest at its edge, meeting the glow drawn over the sphere (see overSphere), and fading out from it.
		float[] at = {radius, 1.1f * radius, 2.2f * radius, CORONA * radius};
		float[] alpha = {0.9f, 0.9f, 0.3f, 0};

		for (int ring = 0; ring + 1 < at.length; ring++) {
			int in = ARGB.colorFromFloat(alpha[ring], tint.x, tint.y, tint.z), out = ARGB.colorFromFloat(alpha[ring + 1], tint.x, tint.y, tint.z);

			for (int i = 0; i < CORONA_SEGMENTS; i++) {
				double a0 = 2 * Math.PI * i / CORONA_SEGMENTS, a1 = 2 * Math.PI * (i + 1) / CORONA_SEGMENTS;
				float c0 = (float) Math.cos(a0), s0 = (float) Math.sin(a0), c1 = (float) Math.cos(a1), s1 = (float) Math.sin(a1);
				quad(pose, buffer, sight.side(), sight.up(), sight.nearer(), at[ring] * c0, at[ring] * s0, in, at[ring + 1] * c0, at[ring + 1] * s0, out,
						at[ring + 1] * c1, at[ring + 1] * s1, out, at[ring] * c1, at[ring] * s1, in);
			}
		}
	}

	/**
	 * The corona's middle, over the sphere: a disc of its star's light just in front of it, fitting its outline,
	 * brighter toward its edge. Drawn with the sphere, after it, in the sphere's own way (blended, on a plain pale
	 * block's texture).
	 */
	private static void overSphere(PoseStack.Pose pose, VertexConsumer buffer, float radius, Vector3f tint, Sight sight, TextureAtlasSprite white) {
		// In front of the sphere, a little, and shrunk to fit its outline as seen from there.
		float before = radius * 1.03f;
		float fit = (float) ((sight.distance() - before) / Math.sqrt(sight.distance() * sight.distance() - radius * radius));
		Vector3f at = new Vector3f(sight.toward()).mul(before);
		Vector3f side = new Vector3f(sight.side()).normalize(fit), up = new Vector3f(sight.up()).normalize(fit);
		Vector3f light = new Vector3f(tint).lerp(new Vector3f(1, 1, 1), 0.5f);
		float[] ring = {0, 0.6f * radius, radius};
		// A shader pack makes it far brighter (it glows): fainter there, so the sphere's swirl still shows through.
		float faint = IRIS && dev.outercraft.client.compat.iris.IrisSky.shaderPackInUse() ? 0.35f : 1;
		float[] alpha = {0.42f * faint, 0.58f * faint, 0.85f * faint};
		float u = (white.getU0() + white.getU1()) / 2, v = (white.getV0() + white.getV1()) / 2;
		// Lit as if facing straight up, the brightest way (facing the camera, it was half dark).
		Vector3f skyward = new Vector3f(0, sight.turned() ? -1 : 1, 0);

		for (int r = 0; r + 1 < ring.length; r++) {
			int in = ARGB.colorFromFloat(alpha[r], light.x, light.y, light.z), out = ARGB.colorFromFloat(alpha[r + 1], light.x, light.y, light.z);

			for (int i = 0; i < CORONA_SEGMENTS; i++) {
				double a0 = 2 * Math.PI * i / CORONA_SEGMENTS, a1 = 2 * Math.PI * (i + 1) / CORONA_SEGMENTS;
				// Clockwise as the camera sees it (side, up and toward it are right-handed), as the sphere's own faces are
				// from outside: facing it, as it is culled from behind.
				lit(pose, buffer, at, side, up, ring[r] * (float) Math.cos(a0), ring[r] * (float) Math.sin(a0), in, u, v, skyward);
				lit(pose, buffer, at, side, up, ring[r] * (float) Math.cos(a1), ring[r] * (float) Math.sin(a1), in, u, v, skyward);
				lit(pose, buffer, at, side, up, ring[r + 1] * (float) Math.cos(a1), ring[r + 1] * (float) Math.sin(a1), out, u, v, skyward);
				lit(pose, buffer, at, side, up, ring[r + 1] * (float) Math.cos(a0), ring[r + 1] * (float) Math.sin(a0), out, u, v, skyward);
			}
		}
	}

	private static void lit(PoseStack.Pose pose, VertexConsumer buffer, Vector3f at, Vector3f side, Vector3f up, float x, float y, int color, float u, float v, Vector3f normal) {
		buffer.addVertex(pose, at.x + side.x * x + up.x * y, at.y + side.y * x + up.y * y, at.z + side.z * x + up.z * y).setColor(color).setUv(u, v)
				.setOverlay(OverlayTexture.NO_OVERLAY).setLight(0xF000F0).setNormal(pose, normal.x, normal.y, normal.z);
	}

	/** A gateway's flares: loops of its star's fire rising off its edge across the view, and falling back. */
	private static void flares(PoseStack.Pose pose, VertexConsumer buffer, float radius, Vector3f tint, dev.outercraft.client.render.StarFlares.Loop[] loops, Sight sight) {
		// Across the line of sight, on the sphere's outline as the camera sees it (see Sight): their feet just outside
		// it, they never cross over the sphere itself.
		Vector3f side = sight.side(), up = sight.up(), nearer = sight.nearer();

		// Hotter than the corona: a little toward white.
		Vector3f hot = new Vector3f(tint).lerp(new Vector3f(1, 0.95f, 0.8f), 0.15f);
		float foot = FLARE_WIDTH * radius / 2;

		int none = ARGB.colorFromFloat(0, hot.x, hot.y, hot.z);
		float[] x = new float[FLARE_SEGMENTS + 1], y = new float[FLARE_SEGMENTS + 1], nx = new float[FLARE_SEGMENTS + 1], ny = new float[FLARE_SEGMENTS + 1];
		int[] color = new int[FLARE_SEGMENTS + 1];

		for (dev.outercraft.client.render.StarFlares.Loop loop : loops) {
			if (loop.strength() < 0.02f) {
				continue;
			}

			// Its middle line across the view, and how bright and thick it is at each point: brightest and thickest
			// at its feet, thinning and fading toward its top.
			for (int k = 0; k <= FLARE_SEGMENTS; k++) {
				double s = k / (double) FLARE_SEGMENTS;
				double angle = dev.outercraft.client.render.StarFlares.angleAlong(loop, s);
				double half = foot * (1 - 0.6 * Math.sin(Math.PI * s));
				double out = Math.max(dev.outercraft.client.render.StarFlares.outAlong(loop, s) * radius, radius + half);
				x[k] = (float) (Math.cos(angle) * out);
				y[k] = (float) (Math.sin(angle) * out);
				color[k] = ARGB.colorFromFloat((float) (0.7 * loop.strength() * (0.35 + 0.65 * Math.abs(2 * s - 1))), hot.x, hot.y, hot.z);
			}

			// Its width lies across its own way at each point (at its feet it runs straight out from the sphere).
			for (int k = 0; k <= FLARE_SEGMENTS; k++) {
				int before = Math.max(k - 1, 0), after = Math.min(k + 1, FLARE_SEGMENTS);
				float tx = x[after] - x[before], ty = y[after] - y[before];
				float length = (float) Math.sqrt(tx * tx + ty * ty);
				float half = (float) (foot * (1 - 0.6 * Math.sin(Math.PI * k / FLARE_SEGMENTS)));
				nx[k] = length < 1e-6f ? 0 : -ty / length * half;
				ny[k] = length < 1e-6f ? 0 : tx / length * half;
			}

			// Soft across: brightest along its middle, fading out to either side.
			for (int k = 0; k < FLARE_SEGMENTS; k++) {
				int j = k + 1;
				quad(pose, buffer, side, up, nearer, x[k] - nx[k], y[k] - ny[k], none, x[k], y[k], color[k], x[j], y[j], color[j], x[j] - nx[j], y[j] - ny[j], none);
				quad(pose, buffer, side, up, nearer, x[k], y[k], color[k], x[k] + nx[k], y[k] + ny[k], none, x[j] + nx[j], y[j] + ny[j], none, x[j], y[j], color[j]);
			}
		}
	}

	/** A quad across the view from four points on it (along its left and up), each with its color; both ways round. */
	private static void quad(PoseStack.Pose pose, VertexConsumer buffer, Vector3f side, Vector3f up, Vector3f at, float x0, float y0, int c0, float x1, float y1, int c1,
			float x2, float y2, int c2, float x3, float y3, int c3) {
		point(pose, buffer, side, up, at, x0, y0, c0);
		point(pose, buffer, side, up, at, x1, y1, c1);
		point(pose, buffer, side, up, at, x2, y2, c2);
		point(pose, buffer, side, up, at, x3, y3, c3);
		point(pose, buffer, side, up, at, x3, y3, c3);
		point(pose, buffer, side, up, at, x2, y2, c2);
		point(pose, buffer, side, up, at, x1, y1, c1);
		point(pose, buffer, side, up, at, x0, y0, c0);
	}

	private static void point(PoseStack.Pose pose, VertexConsumer buffer, Vector3f side, Vector3f up, Vector3f at, float x, float y, int color) {
		buffer.addVertex(pose, at.x + side.x * x + up.x * y, at.y + side.y * x + up.y * y, at.z + side.z * x + up.z * y).setColor(color);
	}

}
