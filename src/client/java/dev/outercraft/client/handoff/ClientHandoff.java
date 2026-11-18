package dev.outercraft.client.handoff;

import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.view.CameraRoll;
import dev.outercraft.client.view.PlayerOrientation;
import dev.outercraft.handoff.Handoff;
import dev.outercraft.handoff.HandoffPayload;
import dev.outercraft.physics.Orientation;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * Client side of changing frame: crossing a cube edge, or passing through the ceiling into or out
 * of space. The client notices the crossing itself and moves its own player at once (position, speed,
 * view, chunk storage), then tells the server, which checks the claim. Waiting for the server
 * instead would mean a visible stutter.
 *
 * <p>What happens to the view depends on where the crossing is:
 * <ul>
 * <li>Near the ground the player is upright before and after, and "upright" turns a quarter turn.
 * Their yaw and pitch are recalculated to keep them looking the same way, and a short camera roll
 * hides the change of "up".</li>
 * <li>High up or in space, the player's own "up" is already pointing away from the planet, the same
 * physical direction on both sides. Their tilt is simply re-expressed in the new map's axes and
 * nothing visible happens at all.</li>
 * </ul>
 */
public final class ClientHandoff {
	private static final float RADIANS = (float) (Math.PI / 180.0);

	/** For tests: how long re-sorting the client's chunks took at the last crossing. */
	public static volatile long lastChunkReorganiseNanos, lastCrossingMillis;

	private ClientHandoff() {
	}

	/** Called at the end of every client tick, after the player has moved. */
	public static void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		ClientLevel level = minecraft.level;

		if (player == null || level == null || !UniverseDimension.is(level) || player.isPassenger()) {
			return;
		}

		Universe universe = Universe.layout();
		Frame from = universe.frameAt(player.getBlockX(), player.getBlockZ());

		if (from == null) {
			return;
		}

		double t = UniverseClock.time(level);
		Frame to = Handoff.target(universe, from, player.getX(), player.getY(), player.getZ(), t);

		if (to.id() == from.id() && to.body() == from.body()) {
			return;
		}

		Vec3 v = player.getDeltaMovement();
		float oldYaw = player.getYRot(), oldPitch = player.getXRot();
		Handoff.Result r = Handoff.compute(universe, from, to, player.getX(), player.getY(), player.getZ(), v.x, v.y, v.z, oldYaw, oldPitch, t);
		Quaternionf turn = new Quaternionf().setFromNormalized(new Matrix3f().set(from.transform().rotationTo(to.transform()).toColumnMajor3x3()));
		Vector3f upThere = Orientation.targetUp(to, r.x(), r.y(), r.z(), player.onGround(), new Vector3f());
		boolean upright = PlayerOrientation.isUpright() && upThere.y > 0.99999f;
		float yaw = upright ? r.yaw() : oldYaw, pitch = upright ? r.pitch() : oldPitch;

		player.snapTo(r.x(), r.y(), r.z(), yaw, pitch);
		player.setDeltaMovement(r.vx(), r.vy(), r.vz());

		if (upright) {
			player.setYHeadRot(yaw);
			player.setYBodyRot(yaw);
			player.yBob = player.yBobO = yaw;
			player.xBob = player.xBobO = pitch;
			CameraRoll.start(turn.mul(cameraOrientation(oldYaw, oldPitch), new Quaternionf()).mul(cameraOrientation(yaw, pitch).invert()), turn.transform(new Vector3f(0, 1, 0)));
		} else {
			PlayerOrientation.changeFrame(turn);
		}

		// The player's box has just pivoted about their feet; if that put them inside a block, lift them
		// out along the new "up".
		for (int i = 0; !to.isSpace() && i < 12 && !level.noCollision(player, player.getBoundingBox()); i++) {
			player.setPos(player.getX(), player.getY() + 0.25, player.getZ());
			player.setOldPosAndRot();
		}

		// Same thing the server will tell us shortly; doing it now keeps the new surroundings loaded.
		lastCrossingMillis = System.currentTimeMillis();
		long reorganiseStart = System.nanoTime();
		level.getChunkSource().updateViewCenter(player.chunkPosition().x(), player.chunkPosition().z());
		lastChunkReorganiseNanos = System.nanoTime() - reorganiseStart;

		dev.outercraft.client.render.seam.SeamMeshing.onCrossing();
		ClientPlayNetworking.send(new HandoffPayload(to.body().index(), to.id(), player.getX(), player.getY(), player.getZ(), r.vx(), r.vy(), r.vz(), yaw, pitch));
	}

	/** Mirrors vanilla's {@code Camera.setRotation}. */
	private static Quaternionf cameraOrientation(float yaw, float pitch) {
		return new Quaternionf().rotationYXZ((float) Math.PI - yaw * RADIANS, -pitch * RADIANS, 0);
	}
}
