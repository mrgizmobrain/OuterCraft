package dev.outercraft.client.view;

import org.joml.Quaternionf;
import org.joml.Vector3f;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.physics.Orientation;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * The local player's tilt (see {@link Orientation}): how their own "up" is turned away from the up
 * of the map they are in. Upright on and near the ground; in space it keeps the planet beneath them.
 *
 * <p>The camera, the direction the player is treated as looking in (for rocket thrust and for what
 * the crosshair is on), and the position of the eyes above the feet all go through this. The
 * player's yaw and pitch stay ordinary numbers, measured inside the tilted frame, so the mouse works
 * as usual: left and right turn about "up", wherever that is.
 */
public final class PlayerOrientation {
	private static final Quaternionf tilt = new Quaternionf(), previousTilt = new Quaternionf();

	private PlayerOrientation() {
	}

	/** Called at the end of every client tick, after movement and any change of frame. */
	public static void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		previousTilt.set(tilt);

		if (player == null || minecraft.level == null || !UniverseDimension.is(minecraft.level)) {
			tilt.identity();
			previousTilt.identity();
			return;
		}

		Frame frame = Universe.layout().frameAt(player.getBlockX(), player.getBlockZ());
		Vector3f targetUp = frame == null ? new Vector3f(0, 1, 0)
				: Orientation.targetUp(frame, player.getX(), player.getY(), player.getZ(), player.onGround(), new Vector3f());
		boolean aligned = Orientation.steer(tilt, targetUp);

		// Back upright: whatever turn about the vertical is left over goes into the player's yaw, where
		// it belongs, and the tilt disappears. The view does not change.
		if (aligned && targetUp.y > 0.99999f && !(tilt.x == 0 && tilt.y == 0 && tilt.z == 0)) {
			float turn = Orientation.turnAboutVertical(tilt);
			player.setYRot(player.getYRot() - turn);
			player.yRotO -= turn;
			player.setYHeadRot(player.getYHeadRot() - turn);
			player.yHeadRotO -= turn;
			player.setYBodyRot(player.yBodyRot - turn);
			player.yBodyRotO -= turn;
			player.yBob -= turn;
			player.yBobO -= turn;
			tilt.identity();
			previousTilt.identity();
		}
	}

	/** True when the player is simply upright in their map (the usual case). */
	public static boolean isUpright() {
		return tilt.x == 0 && tilt.y == 0 && tilt.z == 0 && previousTilt.x == 0 && previousTilt.y == 0 && previousTilt.z == 0;
	}

	/** True while the player's own axes are turned away from their map's (this tick's tilt). */
	public static boolean isTilted() {
		return !(tilt.x == 0 && tilt.y == 0 && tilt.z == 0);
	}

	/** This tick's tilt: the turn from the map's axes to the player's own. */
	public static Quaternionf tilt(Quaternionf out) {
		return out.set(tilt);
	}

	/** The player has been moved to another frame whose axes are turned by {@code rotation} relative to the old one. */
	public static void changeFrame(Quaternionf rotation) {
		tilt.premul(rotation);
		previousTilt.premul(rotation);
	}

	/** The tilt at a point between the last tick and this one. */
	public static Quaternionf at(float partialTick, Quaternionf out) {
		return previousTilt.slerp(tilt, partialTick, out);
	}

	private static float framePartialTick() {
		return Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(true);
	}

	/**
	 * The tilt to draw this frame with, for the camera. Returns false (and leaves {@code out} as "no
	 * rotation") when there is nothing to apply.
	 */
	public static boolean view(Quaternionf out) {
		out.identity();
		Minecraft minecraft = Minecraft.getInstance();

		if (isUpright() || minecraft.player == null || minecraft.getCameraEntity() != minecraft.player) {
			return false;
		}

		at(framePartialTick(), out);
		return true;
	}

	/**
	 * Which way from the feet the eyes are, this frame. Normally straight up the map; tilted with the
	 * player; and, for the moment after crossing a cube edge, easing over from where "up" used to be
	 * so the eyes do not jump. Returns false when it is simply straight up.
	 */
	public static boolean eyeDirection(Vector3f out) {
		Quaternionf t = new Quaternionf();
		boolean tilted = view(t);
		out.set(0, 1, 0).rotate(t);
		return CameraRoll.blendEyeDirection(out) || tilted;
	}

	/** Turns a direction worked out from the player's yaw and pitch into the direction it really is in their map. */
	public static Vec3 orient(Entity entity, Vec3 direction, float partialTick) {
		if (isUpright() || entity != Minecraft.getInstance().player) {
			return direction;
		}

		Vector3f v = at(partialTick, new Quaternionf()).transform(new Vector3f((float) direction.x, (float) direction.y, (float) direction.z));
		return new Vec3(v.x, v.y, v.z);
	}

	/** The opposite of {@link #orient}: a real direction in the map, expressed inside the player's tilted frame. */
	public static Vec3 toLocal(Vec3 direction) {
		Vector3f v = new Quaternionf(tilt).conjugate().transform(new Vector3f((float) direction.x, (float) direction.y, (float) direction.z));
		return new Vec3(v.x, v.y, v.z);
	}

	/** The player's up direction right now, in their map's axes. */
	public static Vector3f up(Vector3f out) {
		return tilt.transform(out.set(0, 1, 0));
	}
}
