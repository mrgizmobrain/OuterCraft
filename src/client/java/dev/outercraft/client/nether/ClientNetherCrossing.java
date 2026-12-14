package dev.outercraft.client.nether;

import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.view.CameraRoll;
import dev.outercraft.nether.NetherCrossPayload;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.nether.NetherLayers.Layer;

/**
 * The player's moves between the Nether's layers ({@link NetherLayers}): made at once on the client, at the
 * end of the tick that took them over the edge, and told to the server, which checks them. Into or out of
 * the roof, which is upside down, the view rolls over to its new up instead of snapping.
 */
public final class ClientNetherCrossing {
	private static final float RADIANS = (float) (Math.PI / 180);

	/** For tests: crossings made, and the last one's layers. */
	public static volatile int crossings;
	public static volatile String last = "";

	private ClientNetherCrossing() {
	}

	public static void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		ClientLevel level = minecraft.level;

		if (player == null || level == null || !NetherLayers.is(level) || player.isPassenger()) {
			return;
		}

		Layer to = NetherLayers.leftFor(player.getX(), player.getY(), player.getZ());

		if (to == null) {
			return;
		}

		Layer from = NetherLayers.layerAt(player.getZ());
		double ticks = level.getGameTime();
		Vector3d at = NetherLayers.between(from, to, player.getX(), player.getY(), player.getZ(), ticks, new Vector3d());
		Vec3 v = player.getDeltaMovement();
		Vector3d velocity = NetherLayers.velocityBetween(from, to, v.x, v.y, v.z, new Vector3d());
		float oldYaw = player.getYRot(), oldPitch = player.getXRot();
		float yaw = NetherLayers.yawBetween(from, to, oldYaw), pitch = NetherLayers.pitchBetween(from, to, oldPitch);

		player.snapTo(at.x, at.y, at.z, yaw, pitch);
		player.setDeltaMovement(velocity.x, velocity.y, velocity.z);
		player.setYHeadRot(yaw);
		player.setYBodyRot(yaw);
		player.yBob = player.yBobO = yaw;
		player.xBob = player.xBobO = pitch;
		player.resetFallDistance();

		if (NetherLayers.turned(from, to)) {
			// The look is kept; what was up is now down: start the camera where it was and let it roll upright.
			Quaternionf turn = new Quaternionf().rotationX((float) Math.PI);
			CameraRoll.start(turn.mul(cameraOrientation(oldYaw, oldPitch), new Quaternionf()).mul(cameraOrientation(yaw, pitch).invert()), new Vector3f(0, -1, 0));
		}

		level.getChunkSource().updateViewCenter(player.chunkPosition().x(), player.chunkPosition().z());
		ClientPlayNetworking.send(new NetherCrossPayload(to.ordinal(), at.x, at.y, at.z, velocity.x, velocity.y, velocity.z, yaw, pitch));
		crossings++;
		last = from + " to " + to;
	}

	/** Mirrors vanilla's {@code Camera.setRotation}. */
	private static Quaternionf cameraOrientation(float yaw, float pitch) {
		return new Quaternionf().rotationYXZ((float) Math.PI - yaw * RADIANS, -pitch * RADIANS, 0);
	}
}
