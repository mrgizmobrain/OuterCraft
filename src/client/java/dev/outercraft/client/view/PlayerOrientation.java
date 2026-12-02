package dev.outercraft.client.view;

import org.joml.Quaternionf;
import org.joml.Vector3f;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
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

	/**
	 * While weightless the view is free: kept whole as one rotation, turned about its own axes by the
	 * mouse and the roll keys with no limit (see {@link Orientation#turn}). The player's yaw and pitch
	 * are then simply where it looks, so the server and the rest of the game see the right direction,
	 * and the tilt is the rest of it, a roll about that direction.
	 */
	private static boolean free;
	private static final Quaternionf freeView = new Quaternionf();
	/** The yaw and pitch last given to the player while free, to notice anything else changing them. */
	private static float freeYaw, freePitch;
	/** How far the view was rolled at the last tick, in degrees, which is drawn spread over the time until the next. */
	private static float lastRoll;

	/** Mouse movement to degrees, as the game turns the player ({@code Entity.turn}). */
	private static final float MOUSE_DEGREES = 0.15f;

	private PlayerOrientation() {
	}

	/** Called at the end of every client tick, after movement and any change of frame. */
	public static void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		previousTilt.set(tilt);

		if (player == null || minecraft.level == null || !UniverseDimension.is(minecraft.level)) {
			tilt.identity();
			previousTilt.identity();
			free = false;
			return;
		}

		Frame frame = Universe.layout().frameAt(player.getBlockX(), player.getBlockZ());

		// Weightless, or far out from any body, the view is free and stays turned however it is.
		if (frame != null && !Orientation.steers(frame, player.getX(), player.getY(), player.getZ())) {
			if (!free) {
				startFree(player);
			} else {
				follow(player);
			}

			return;
		}

		Vector3f targetUp = frame == null ? new Vector3f(0, 1, 0)
				: Orientation.targetUp(frame, player.getX(), player.getY(), player.getZ(), player.onGround(), new Vector3f());

		if (free) {
			endFree(player, targetUp);
		}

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

	/** Whether the view is free (the player is weightless): see {@link #free}. */
	public static boolean isFree() {
		return free;
	}

	/** Weightless from now on: the view as it is becomes the free view. */
	private static void startFree(LocalPlayer player) {
		Orientation.cameraRotation(player.getYRot(), player.getXRot(), freeView).premul(tilt).normalize();
		free = true;
		lastRoll = 0;
		sync(player);
	}

	/**
	 * Something other than the free view has turned the player (a teleport, say): while free, their yaw
	 * and pitch are where they really look, so the view is turned the shortest way to look there,
	 * keeping its roll.
	 */
	private static void follow(LocalPlayer player) {
		if (Math.abs(player.getYRot() - freeYaw) > 1e-3f || Math.abs(player.getXRot() - freePitch) > 1e-3f) {
			Vector3f was = Orientation.forwardOf(freeView, new Vector3f());
			Vector3f now = Orientation.forwardOf(Orientation.cameraRotation(player.getYRot(), player.getXRot(), new Quaternionf()), new Vector3f());
			freeView.premul(new Quaternionf().rotationTo(was, now)).normalize();
			sync(player);
		}
	}

	/** Gives the player the yaw and pitch the free view looks along, and the tilt that makes up the rest of it. */
	private static void sync(LocalPlayer player) {
		float[] look = Orientation.yawAndPitch(Orientation.forwardOf(freeView, new Vector3f()));
		// The same direction as close as can be to the yaw it had, so it never spins round a whole turn.
		float yaw = player.getYRot() + Mth.wrapDegrees(look[0] - player.getYRot()), pitch = Mth.clamp(look[1], -90, 90);
		setLook(player, yaw, pitch);
		freeYaw = player.getYRot();
		freePitch = player.getXRot();
		Orientation.tiltFor(freeView, freeYaw, freePitch, tilt);
		previousTilt.set(tilt);
	}

	private static void setLook(LocalPlayer player, float yaw, float pitch) {
		float turned = yaw - player.getYRot();
		player.setYRot(yaw);
		player.yRotO = yaw;
		player.setXRot(pitch);
		player.xRotO = pitch;
		player.setYHeadRot(yaw);
		player.yHeadRotO = yaw;
		player.setYBodyRot(player.yBodyRot + turned);
		player.yBodyRotO += turned;
	}

	/**
	 * No longer weightless: the free view is split back into a tilt and a yaw and pitch measured from
	 * {@code up}, the up steering is about to turn toward, without changing what it shows. Steering
	 * then rolls it level.
	 */
	private static void endFree(LocalPlayer player, Vector3f up) {
		float[] look = Orientation.fold(freeView, up, tilt);
		setLook(player, player.getYRot() + Mth.wrapDegrees(look[0] - player.getYRot()), look[1]);
		previousTilt.set(tilt);
		free = false;
		lastRoll = 0;
	}

	/**
	 * The mouse has moved: while free, it turns the view about its own up and left-right axes, as far as
	 * it goes. Returns false, doing nothing, for anything but the local player, or when not free.
	 */
	public static boolean turnFree(Entity entity, double xo, double yo) {
		LocalPlayer player = Minecraft.getInstance().player;

		if (!free || entity != player || player.isPassenger()) {
			return false;
		}

		follow(player);
		Orientation.turn(freeView, (float) xo * MOUSE_DEGREES, (float) yo * MOUSE_DEGREES);
		sync(player);
		return true;
	}

	/** Once a tick: rolls the free view to the right by this many degrees (to the left if negative; nothing unless free). */
	public static void roll(LocalPlayer player, float degrees) {
		lastRoll = free ? degrees : 0;

		if (free && degrees != 0) {
			follow(player);
			Orientation.roll(freeView, degrees);
			sync(player);
		}
	}

	/**
	 * Where the local player's eyes are while free: turned with the view about the middle of their
	 * (small, cube-shaped) body, not about their feet, so they are always inside it whichever way they
	 * face, close to where the server, which does not know the view's tilt, has them.
	 */
	public static Vec3 eyePosition(Entity entity, Vec3 eyes, float partialTick) {
		if (!free || entity != Minecraft.getInstance().player) {
			return eyes;
		}

		double eye = entity.getEyeHeight(), half = entity.getBbHeight() / 2;
		Vec3 up = entity.getUpVector(partialTick);
		return eyes.add(up.x * (eye - half), half - eye + up.y * (eye - half), up.z * (eye - half));
	}

	/** The free view (see {@link #free}): the camera's rotation, from its own axes (-x left, +y up, -z forward) to the map's. Meaningful only while free. */
	public static Quaternionf freeView(Quaternionf out) {
		return out.set(freeView);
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
		freeView.premul(rotation);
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

		if (minecraft.player == null || minecraft.getCameraEntity() != minecraft.player) {
			return false;
		}

		if (free && lastRoll != 0) {
			// Last tick's roll, drawn spread over the time until the next instead of all at once.
			float partialTick = framePartialTick();
			Quaternionf camera = Orientation.cameraRotation(minecraft.player.getViewYRot(partialTick), minecraft.player.getViewXRot(partialTick), new Quaternionf());
			out.set(freeView).rotateZ((float) Math.toRadians(lastRoll) * (1 - partialTick)).mul(camera.conjugate());
			return true;
		}

		if (isUpright()) {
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
