package dev.outercraft.client.nether;

import org.joml.Quaternionf;
import org.joml.Vector3d;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.view.PlayerOrientation;
import dev.outercraft.nether.NetherCrossPayload;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.nether.NetherLayers.Layer;

/**
 * The player's moves between the Nether's layers ({@link NetherLayers}): made at once on the client, at the
 * end of the tick that took them over the edge, and told to the server, which checks them. The view is kept as
 * it was through every crossing (the roof is upside down): see {@link PlayerOrientation#crossLayers}.
 */
public final class ClientNetherCrossing {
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
		// The pitch is kept as it is (2026-12-19): the player's own frame goes over whole, as the tilt below, so that their
		// own up stays the old layer's, straight down the band's y out of the roof, whichever way they look. (The roof's
		// pitch turned to the band's, as for things, left the frame tipped by twice it, so that turning about one's own
		// up swung the horizon crooked.) Only the yaw is turned, so that ahead stays ahead on the ground.
		float yaw = NetherLayers.yawBetween(from, to, oldYaw), pitch = oldPitch;

		player.snapTo(at.x, at.y, at.z, yaw, pitch);
		player.setDeltaMovement(velocity.x, velocity.y, velocity.z);
		player.setYHeadRot(yaw);
		player.setYBodyRot(yaw);
		player.yBob = player.yBobO = yaw;
		player.xBob = player.xBobO = pitch;
		player.resetFallDistance();

		// The view is kept exactly as it was, as a tilt (asked for on 2026-12-16, "keep your up"): the band has no up of
		// its own, and a layer's gravity swings the player upright as it fades in (see PlayerOrientation.netherTick).
		Quaternionf turn = NetherLayers.turned(from, to) ? new Quaternionf().rotationX((float) Math.PI) : new Quaternionf();
		PlayerOrientation.crossLayers(turn, oldYaw, oldPitch, yaw, pitch);

		level.getChunkSource().updateViewCenter(player.chunkPosition().x(), player.chunkPosition().z());
		ClientPlayNetworking.send(new NetherCrossPayload(to.ordinal(), at.x, at.y, at.z, velocity.x, velocity.y, velocity.z, yaw, pitch));
		crossings++;
		last = from + " to " + to;
	}

}
