package dev.outercraft.client.nether;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;

import com.mojang.blaze3d.vertex.PoseStack;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.blockentity.BeaconRenderer;
import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.StarFlares;
import dev.outercraft.nether.NetherGateways;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.nether.NetherLayers.Layer;
import dev.outercraft.universe.Universe;

/**
 * Draws the stars' gateways in the Nether's band ({@link NetherGateways}): each a sphere of the Nether
 * portal's swirl, in a corona of its star's color, on a beam of that color across the band from the floor
 * to the roof. Drawn from whichever layer the camera is in, as far as it has slid and turned, and full
 * bright, through the haze, so that they are landmarks from afar. Here their beams, in the world; the spheres
 * and their flares ({@link GatewaysOverPicture}) and coronas ({@link GlowOverPicture}) over the finished picture,
 * so that shader packs show them too.
 */
public final class GatewayRenderer {
	/** How far off (across, in the band) gateways are drawn, and their beams. */
	private static final double REACH = 640;

	/** For tests: gateways drawn in the last frame, and the nearest one's system and distance. */
	public static volatile int drawnLastFrame;
	public static volatile int nearest = -1;
	public static volatile double nearestDistance = Double.NaN;

	private GatewayRenderer() {
	}

	public static void submit(LevelRenderContext context) {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.level == null || !NetherLayers.is(minecraft.level) || !DistantBodies.knowsUniverse()) {
			return;
		}

		Universe universe = ClientSystem.current();
		NetherGateways gateways = NetherGateways.of(universe);
		Vec3 camera = context.levelState().cameraRenderState.pos;
		double ticks = minecraft.level.getGameTime() + minecraft.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		Layer own = NetherLayers.layerAt(camera.z);
		Vector3d eye = NetherLayers.toSpace(own, camera.x, camera.y, camera.z, ticks, new Vector3d());
		PoseStack poseStack = context.poseStack();
		Vector3d place = new Vector3d(), inMap = new Vector3d();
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
			boolean turned = NetherLayers.turned(Layer.BAND, own);
			double x = inMap.x - camera.x, y = inMap.y - camera.y, z = inMap.z - camera.z;
			GatewaysOverPicture.Sight sight = GatewaysOverPicture.Sight.of(camera, inMap, radius, turned);
			// Its sphere and flares (as its star's, see StarFlares, each gateway's from its star's seed), and its corona,
			// over the finished picture.
			GatewaysOverPicture.gateway(x, y, z, radius, tint, turned, sight,
					sight == null ? null : StarFlares.at(0x5EED_6A7EL + system * 0x9E3779B97F4A7C15L, ticks));

			if (sight != null) {
				GlowOverPicture.gateway(x, y, z, radius, tint);
			}

			// The beam, from the band's bottom to its top through the gateway: not past the fog (2026-12-19), as the game's
			// own beam shader draws it through it.
			if (Math.hypot(x, z) - radius > FarGroundRenderer.fogCull) {
				drawn[0]++;
				return;
			}

			poseStack.pushPose();
			poseStack.translate(x, y, z);

			// Upside down from the roof (a half turn about x).
			if (turned) {
				poseStack.mulPose(new Matrix4f().scaling(1, -1, -1));
			}

			poseStack.translate(-0.5, NetherLayers.FLOOR_TOP - place.y, -0.5);
			float scale = Math.max(1, radius / 3);
			BeaconRenderer.submitBeaconBeam(poseStack, context.submitNodeCollector(), BeaconRenderer.BEAM_LOCATION, 1, time, 0,
					NetherLayers.ROOF_BOTTOM - NetherLayers.FLOOR_TOP, color, 0.2f * scale, 0.25f * scale);
			poseStack.popPose();
			drawn[0]++;
		});

		drawnLastFrame = drawn[0];
		nearest = closestSystem[0];
		nearestDistance = closestSystem[0] < 0 ? Double.NaN : closest[0];
	}
}
