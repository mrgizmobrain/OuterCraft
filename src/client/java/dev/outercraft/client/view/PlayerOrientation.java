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

		// Teleported (moved far in a tick, not by crossing an edge): a view held over an edge is let go, upright.
		boolean jumped = player.position().distanceToSqr(lastPosition) > TELEPORTED * TELEPORTED && !changedFrame;
		lastPosition = player.position();
		changedFrame = false;

		if (held && jumped) {
			tilt.identity();
			previousTilt.identity();
		}

		if (held && !isTilted()) {
			held = false;
		}

		// Over an edge, the view is held where it looks (see held), and only its roll is taken out.
		if (held) {
			levelHeld(player, targetUp);
			return;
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
		changedFrame = true;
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
			return lean(minecraft.player, framePartialTick(), out);
		}

		at(framePartialTick(), out);
		return true;
	}

	/**
	 * Upright near a boundary between faces: the turn leaning the view over the edge ({@link Orientation#edgeUp}),
	 * at the feet's place between the last tick and this one. Returns false (and leaves {@code out} as "no
	 * rotation") where there is none: tilted, free, riding, or away from boundaries.
	 */
	public static boolean lean(LocalPlayer player, float partialTick, Quaternionf out) {
		return lean(player, partialTick, out, false);
	}

	/**
	 * Whether the view leans over edges as the player goes over them ({@link Orientation#edgeUp}). Off for
	 * now (2026-12-02): it is being tried with the view held over edges instead, see {@link #held}.
	 */
	private static final boolean LEAN_OVER_EDGES = false;

	/**
	 * Over an edge, the view is held looking where it looked (asked for on 2026-12-02, to be tried
	 * everywhere: walking, in caves, flying): at the crossing it is kept rather than turned upright, as a
	 * tilt, so the crosshair stays on what it was on and a flier flies on straight where they look. What
	 * the crossing turns sideways is then rolled level about the crosshair by itself, in about half a
	 * second ({@link #levelHeld}; at first only as the player turned the view, which felt janky looking
	 * along an edge), after which they are simply upright again, looking the same way. Looking (nearly)
	 * straight up or down there is no horizon to level: it stays held until they look away, or go back
	 * over. Meanwhile the movement keys walk the way the view faces along the ground ({@link #walkingYaw}).
	 */
	private static boolean held;
	/** Where the player was at the last tick, and whether they have changed frame since: to tell a teleport. */
	private static Vec3 lastPosition = Vec3.ZERO;
	private static boolean changedFrame;
	/** Moved farther than this in a tick (blocks), not by changing frame, the player was teleported. */
	private static final double TELEPORTED = 8;
	/** How fast a held view is rolled level, degrees a tick at most (a quarter turn in about half a second). */
	private static final float LEVELLING = 9;
	/**
	 * How far from straight up or down the view must look (the sine of it) before a held view is rolled level
	 * at all, and from how far at full speed: rolling a view that looks nearly straight up or down only spins
	 * what is in front of it.
	 */
	private static final float LEVEL_FROM = 0.15f, LEVEL_FULLY = 0.5f;
	/** Within this many degrees of level, a held view is level: it becomes an ordinary upright one. */
	private static final float LEVEL = 0.05f;

	/**
	 * A tick of a held view (see {@link #held}): rolled about where it looks toward level with {@code up},
	 * and once level, handed over to the player's yaw and pitch, upright, looking the same way.
	 */
	private static void levelHeld(LocalPlayer player, Vector3f up) {
		Quaternionf view = Orientation.cameraRotation(player.getYRot(), player.getXRot(), new Quaternionf()).premul(tilt);
		Vector3f forward = Orientation.forwardOf(view, new Vector3f()), own = Orientation.upOf(view, new Vector3f());
		// How far from straight up or down it looks (the sine of the angle).
		float across = forward.cross(up, new Vector3f()).length();

		if (across < 0.01f) {
			return;
		}

		// Level: its up as near the true up as looking this way allows.
		Vector3f level = new Vector3f(forward).mul(-forward.dot(up)).add(up).normalize();
		float roll = (float) Math.toDegrees(Math.atan2(own.cross(level, new Vector3f()).dot(forward), own.dot(level)));

		float speed = Mth.clamp((across - LEVEL_FROM) / (LEVEL_FULLY - LEVEL_FROM), 0, 1) * LEVELLING;

		if (Math.abs(roll) >= LEVEL && Math.abs(roll) > speed) {
			// A step toward level (none looking nearly straight up or down).
			if (speed > 0) {
				tilt.premul(new Quaternionf().rotationAxis((float) Math.toRadians(Math.copySign(speed, roll)), forward)).normalize();
			}

			return;
		}

		// Level by the end of this tick: the last step is taken, and the view handed over to the yaw and pitch.
		// (Not waiting for a tick that starts level: one the player turns the view in never does, as turning
		// about a tilted up rolls it a little.) How it looked at the last tick is kept, for drawing in between.
		Quaternionf before = Orientation.cameraRotation(player.yRotO, player.xRotO, new Quaternionf()).premul(previousTilt);
		{
			float[] look = Orientation.yawAndPitch(forward);
			float yaw = player.getYRot() + Mth.wrapDegrees(look[0] - player.getYRot());
			float turned = yaw - player.getYRot();
			player.setYRot(yaw);
			player.yRotO += turned;
			player.setYHeadRot(player.getYHeadRot() + turned);
			player.yHeadRotO += turned;
			player.setYBodyRot(player.yBodyRot + turned);
			player.yBodyRotO += turned;
			player.yBob += turned;
			player.yBobO += turned;
			float tipped = look[1] - player.getXRot();
			player.setXRot(look[1]);
			player.xRotO += tipped;
			player.xBob += tipped;
			player.xBobO += tipped;
			tilt.identity();
			Orientation.tiltFor(before, player.yRotO, player.xRotO, previousTilt);
			held = false;
		}
	}

	/** While held, how far the way the movement keys go is turned from the player's yaw (see {@link #walkingYaw}). */
	private static float walkingTurn;

	/**
	 * The yaw the movement keys go by on the ground: the player's own, or while the view is held over an edge,
	 * the way they were going folded over the edge (going on away from it; see {@code Handoff.fold}), turning
	 * as they turn.
	 */
	public static float walkingYaw(LocalPlayer player) {
		return held && !free && isTilted() ? player.getYRot() + walkingTurn : player.getYRot();
	}

	/** Whether the view is held as it was while flying over an edge (see {@link #held}). */
	public static boolean heldOverEdge() {
		return held;
	}

	/** Crossed an edge flying, the view kept as it was: it stays so while flying (see {@link #held}). */
	public static void holdOverEdge(float walkingYaw, float yaw) {
		held = isTilted();
		walkingTurn = Mth.wrapDegrees(walkingYaw - yaw);
	}

	/** Flying the player's own way, creative or with wings: where the view is held over edges. */
	public static boolean flying(LocalPlayer player) {
		return player.getAbilities().flying || player.isFallFlying();
	}

	private static boolean lean(LocalPlayer player, float partialTick, Quaternionf out, boolean evenFlying) {
		out.identity();

		if (!LEAN_OVER_EDGES || free || !isUpright() || player.isPassenger() || !evenFlying && flying(player) || player.level() == null || !UniverseDimension.is(player.level())) {
			return false;
		}

		double x = Mth.lerp(partialTick, player.xo, player.getX()), y = Mth.lerp(partialTick, player.yo, player.getY()), z = Mth.lerp(partialTick, player.zo, player.getZ());
		return leanAt(x, y, z, out) && !inAHole(player.level(), x, y, z);
	}

	/** Below the ground round about by more than this, in blocks, the view does not lean. */
	private static final int HOLE = 2;

	/**
	 * Whether a place is down in a hole, a shaft or under an overhang: more than {@link #HOLE} blocks below the
	 * highest ground (leaves aside) within two blocks of it. There the boundary between faces runs through
	 * the rock round about, with no edge to go over, so the view does not lean (digging straight down beside
	 * it, say, it stays straight).
	 */
	public static boolean inAHole(net.minecraft.world.level.Level level, double x, double y, double z) {
		int bx = (int) Math.floor(x), bz = (int) Math.floor(z), highest = Integer.MIN_VALUE;

		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				highest = Math.max(highest, level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx + dx, bz + dz));
			}
		}

		return y < highest - HOLE;
	}

	/**
	 * The lean over an edge at a place in the map the player is in, from where it is alone (see {@link #lean},
	 * which also leaves it out in a hole); false where there is none.
	 */
	public static boolean leanAt(double x, double y, double z, Quaternionf out) {
		out.identity();
		Frame frame = Universe.layout().frameAt((int) Math.floor(x), (int) Math.floor(z));
		Vector3f up = new Vector3f();

		if (frame == null || !Orientation.edgeUp(frame, x, y, z, up)) {
			return false;
		}

		out.rotationTo(new Vector3f(0, 1, 0), up);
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
		if (entity != Minecraft.getInstance().player) {
			return direction;
		}

		Quaternionf turn = new Quaternionf();

		if (isUpright() ? !lean(Minecraft.getInstance().player, partialTick, turn) : at(partialTick, turn) == null) {
			return direction;
		}

		Vector3f v = turn.transform(new Vector3f((float) direction.x, (float) direction.y, (float) direction.z));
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
