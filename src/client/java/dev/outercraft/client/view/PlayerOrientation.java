package dev.outercraft.client.view;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.handoff.ClientHandoff;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.client.round.RoundWalk;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.physics.Orientation;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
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
	 * Which way from the feet the eyes are, in the map's axes, at this tick and the last. Usually the player's own up; round an edge,
	 * the up where the feet are ({@link Orientation#edgeUp}), whichever way the player looks. Until 2026-12-23 the eyes went by the
	 * tilt there too, which does not turn for someone walking straight at the edge (the view is held, see {@link #held}): the eyes
	 * stayed over the feet the old way until the view was handed back, and then were 2.3 blocks away in one frame.
	 */
	private static final Vector3f eyes = new Vector3f(0, 1, 0), previousEyes = new Vector3f(0, 1, 0);
	/** How far they swung at the last tick (see {@link Orientation#swingEyes}). */
	private static float eyesSwing;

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
		previousEyes.set(eyes);
		Vector3f round = turnView(minecraft);

		if (round == null) {
			// At once: moved elsewhere, or turning about the middle of the body.
			up(eyes);
			previousEyes.set(eyes);
			eyesSwing = 0;
		} else {
			eyesSwing = Orientation.swingEyes(eyes, round, eyesSwing);
		}
	}

	/** The view turned as it should be by the end of this tick; the way from the feet the eyes should then be, or null to have them there at once, by the tilt. */
	private static @Nullable Vector3f turnView(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		previousTilt.set(tilt);
		boolean elsewhere = false;

		// Into another dimension (or another world): whatever tilt there was stays behind.
		if (minecraft.level != lastLevel) {
			lastLevel = minecraft.level;
			tilt.identity();
			previousTilt.identity();
			free = false;
			held = false;
			elsewhere = true;
		}

		inNether = player != null && NetherLayers.is(minecraft.level);

		if (inNether) {
			netherTick(player);
			return null;
		}

		if (player == null || minecraft.level == null || !UniverseDimension.is(minecraft.level)) {
			tilt.identity();
			previousTilt.identity();
			free = false;
			return null;
		}

		Frame frame = ClientSystem.current().frameAt(player.getBlockX(), player.getBlockY(), player.getBlockZ());

		// Weightless, or far out from any body (out between the stars too, Phase 7c), the view is free and stays turned however it is.
		if (frame != null && !Orientation.steers(frame, player.getX(), player.getY(), player.getZ())
				|| frame == null && Interstellar.isIn(player.getX(), player.getY(), player.getZ())) {
			if (!free) {
				startFree(player);
			} else {
				follow(player);
			}

			return null;
		}

		Vector3f targetUp = frame == null ? new Vector3f(0, 1, 0)
				: Orientation.targetUp(frame, player.getX(), player.getY(), player.getZ(), player.onGround(), new Vector3f());

		if (free) {
			endFree(player, targetUp);
			elsewhere = true;
		}

		// Teleported (moved far in a tick, not by crossing an edge): a view held over an edge is let go, upright.
		boolean jumped = player.position().distanceToSqr(lastPosition) > TELEPORTED * TELEPORTED && !changedFrame;
		lastPosition = player.position();
		changedFrame = false;

		elsewhere |= jumped;

		if (held && jumped) {
			tilt.identity();
			previousTilt.identity();
			held = false;
		}

		// Near an edge the view is held where it looks, and rolled by where the player stands (see held). Not where the
		// floor goes on past it, and so does this face's gravity: on a bridge, it rolled over and back again.
		Vector3f edgeUp = new Vector3f();
		boolean ball = frame != null && frame.isFace() && RoundView.now() != null;
		boolean nearEdge = frame != null && !ball && !player.isPassenger() && Orientation.edgeUp(frame, player.getX(), player.getY(), player.getZ(), edgeUp)
				&& !inAHole(player.level(), player.getX(), player.getY(), player.getZ()) && !ClientHandoff.floorGoesOn(player, frame);

		// (A planet drawn as a ball has no edges: whatever tilt there is from when it was not is leveled like any.)
		held &= !ball;

		// Held coming up to an edge (not by crossing it): upright, the keys walk by the yaw, whatever way the last
		// crossing had them walk (found on 2026-12-20: kept from then, walking straight at an edge turned sideways
		// once the view rolled there).
		if (nearEdge && !held && !isTilted()) {
			held = true;
			walkingTurn = 0;
		}

		if (held && !isTilted() && !nearEdge) {
			held = false;
		}

		if (held) {
			Vector3f round = nearEdge ? edgeUp : targetUp;
			levelHeld(player, round, nearEdge);
			return elsewhere ? null : round;
		}

		boolean aligned = Orientation.steer(tilt, targetUp);

		if (aligned && targetUp.y > UPRIGHT) {
			dropUprightTilt(player);
		}

		return elsewhere ? null : up(new Vector3f());
	}

	/**
	 * Back upright: whatever turn about the vertical is left over goes into the player's yaw, where it belongs,
	 * and the tilt disappears. The view does not change; how it was at the last tick is kept, for drawing in between.
	 */
	private static void dropUprightTilt(LocalPlayer player) {
		if (!(tilt.x == 0 && tilt.y == 0 && tilt.z == 0)) {
			float turn = Orientation.turnAboutVertical(tilt);
			turnWhole(player, -turn);
			previousTilt.rotateY((float) -Math.toRadians(turn)).normalize();
			tilt.identity();
		}
	}

	/**
	 * How much of a direction points straight up for it to be up: all of it, but for rounding. (It was a quarter of a degree less, and on every
	 * way down from space the view twitched by that, until 2026-12-28.)
	 */
	private static final float UPRIGHT = 0.9999999f;

	/** Turns the player by some degrees about the vertical, as if they had always been turned so. */
	private static void turnWhole(LocalPlayer player, float turn) {
		player.setYRot(player.getYRot() + turn);
		player.yRotO += turn;
		player.setYHeadRot(player.getYHeadRot() + turn);
		player.yHeadRotO += turn;
		player.setYBodyRot(player.yBodyRot + turn);
		player.yBodyRotO += turn;
		player.yBob += turn;
		player.yBobO += turn;
	}

	/** The level the player was last in, to notice a change of dimension; and whether that is the Nether. */
	private static Object lastLevel;
	private static boolean inNether;
	/**
	 * In the Nether, how fast a tilted player is swung upright, in degrees a tick, where its layer's gravity is
	 * full (a half turn in 15 ticks); and once on the ground, to finish it (the old roll at the edge took 9).
	 */
	private static final float NETHER_SWING = 12, NETHER_LANDED = 15;
	/** Within this angle (radians) of upright, a swing is done. */
	private static final float NETHER_UPRIGHT = 1e-4f;
	/** Looking farther than this from straight up or down (the sine of it), a swing is a roll about the way one looks. */
	private static final float NETHER_ROLLS_FROM = 0.05f;

	/**
	 * A tick of the view in the Nether (asked for on 2026-12-16, "keep your up"): the band has no up of its own.
	 * Crossing between layers keeps the view as it is, as a tilt ({@link #crossLayers}): from the floor to the band
	 * and back nothing changes, as their maps are the same way up, and leaving the roof, which is upside down, the
	 * player stays the roof's way up through the band. In the band, where nothing pulls, the tilt stays as it is;
	 * in a layer, its gravity swings the player feet first as it fades in over the band's edge
	 * ({@link dev.outercraft.nether.NetherLayers#gravityAt}), at a pace set by its pull, and on the ground it is
	 * finished. So floor to band to roof feels exactly like roof to band to floor.
	 */
	private static void netherTick(LocalPlayer player) {
		free = false;
		held = false;

		// (Floating in the band, one keeps one's own up whatever one touches: its blocks' tops count as ground, and head down over
		// them the view swung a bit further upright with each touch, until 2026-12-25.)
		if (!isTilted() || NetherLayers.layerAt(player.getZ()) == NetherLayers.Layer.BAND) {
			return;
		}

		double pull = player.onGround() ? 1 : NetherLayers.gravityAt(player.getY(), player.getZ());

		if (pull <= 0) {
			return;
		}

		float most = (float) (player.onGround() ? NETHER_LANDED : NETHER_SWING * pull);
		// Rolled about the way the player looks, toward level (as a view held over a planet's edge is), and once level,
		// handed back to the yaw and pitch, upright, looking the same way. (Looking nearly straight up or down, where
		// rolling only spins what is ahead, their up is turned straight toward the layer's instead.)
		Quaternionf view = Orientation.cameraRotation(player.getYRot(), player.getXRot(), new Quaternionf()).premul(tilt);
		Vector3f forward = Orientation.forwardOf(view, new Vector3f()), own = Orientation.upOf(view, new Vector3f());
		Vector3f vertical = new Vector3f(0, 1, 0);

		if (forward.cross(vertical, new Vector3f()).length() > NETHER_ROLLS_FROM) {
			Vector3f level = new Vector3f(forward).mul(-forward.dot(vertical)).add(vertical).normalize();
			float roll = (float) Math.atan2(own.cross(level, new Vector3f()).dot(forward), own.dot(level));
			float step = Math.min(Math.abs(roll), (float) Math.toRadians(most));
			tilt.premul(new Quaternionf().rotationAxis(Math.copySign(step, roll), forward)).normalize();

			if (step >= Math.abs(roll) - 1e-6f) {
				handBack(player, forward);
			}

			return;
		}

		Vector3f up = tilt.transform(new Vector3f(0, 1, 0));
		float angle = up.angle(new Vector3f(0, 1, 0));

		if (angle > NETHER_UPRIGHT) {
			float step = Math.min(angle, (float) Math.toRadians(most));
			Vector3f axis = up.cross(0, 1, 0, new Vector3f());

			if (axis.lengthSquared() < 1e-10f) {
				// Exactly upside down: rolled about the way the player looks (across the ground), not head over heels.
				Orientation.forwardOf(view, axis).y = 0;

				if (axis.lengthSquared() < 1e-10f) {
					tilt.transform(axis.set(0, 0, 1));
				}
			}

			tilt.premul(new Quaternionf().rotationAxis(step, axis.normalize())).normalize();

			if (step < angle) {
				return;
			}
		}

		dropUprightTilt(player);
	}

	/**
	 * The player has crossed between the Nether's layers, their yaw and pitch turned from {@code oldYaw} and
	 * {@code oldPitch} to {@code yaw} and {@code pitch} for the new layer's map, which is turned by {@code turn}
	 * from the old one's: the view is kept exactly as it was, the difference carried by the tilt (see netherTick).
	 * With the pitch kept and only the yaw changed, the tilt carries the player's own up over unchanged.
	 */
	public static void crossLayers(Quaternionf turn, float oldYaw, float oldPitch, float yaw, float pitch) {
		Quaternionf change = Orientation.cameraRotation(oldYaw, oldPitch, new Quaternionf())
				.mul(Orientation.cameraRotation(yaw, pitch, new Quaternionf()).invert());
		tilt.premul(turn).mul(change).normalize();
		previousTilt.premul(turn).mul(change).normalize();
		dropUprightIfNone();
	}

	/** Clears a tilt left with no turn at all (a crossing that changes nothing), so the player counts as upright. */
	private static void dropUprightIfNone() {
		if (Math.abs(tilt.w) > 1 - 1e-7f) {
			tilt.identity();
		}

		if (Math.abs(previousTilt.w) > 1 - 1e-7f) {
			previousTilt.identity();
		}
	}

	/**
	 * Whether the eyes turn with the view about the middle of the body, not about the feet: while free, and
	 * tilted in the Nether (floating in its band the roof's way up, say).
	 */
	public static boolean pivotsAtMiddle() {
		return free || inNether && isTilted();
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
	 * Where the local player's eyes are, as the camera has them (so what the crosshair is on is what it
	 * shows). While free: turned with the view about the middle of their (small, cube-shaped) body, not
	 * about their feet, so they are always inside it whichever way they face, close to where the server,
	 * which does not know the view's tilt, has them. Otherwise, leaning over an edge or tilted: up from
	 * the feet the way the eyes are (see {@link #eyeDirection}); the crosshair's ray used to start straight
	 * up the map from the feet while going the leaned way, and clipped the ground at an edge.
	 */
	public static Vec3 eyePosition(Entity entity, Vec3 eyes, float partialTick) {
		if (entity != Minecraft.getInstance().player) {
			return eyes;
		}

		eyes = eyes.add(RoundWalk.between(entity, partialTick).subtract(entity.getPosition(partialTick)));

		if (!pivotsAtMiddle()) {
			Vector3f way = new Vector3f();

			if (!eyeDirection(way, partialTick)) {
				return eyes;
			}

			double eye = entity.getEyeHeight();
			return eyes.add(way.x * eye, way.y * eye - eye, way.z * eye);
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
		// Kept a unit long: each change of frame would otherwise add its rounding, and turned directions came out
		// short (found on 2026-12-19: the look a 0.99996 long after a few).
		tilt.premul(rotation).normalize();
		previousTilt.premul(rotation).normalize();
		freeView.premul(rotation).normalize();
		rotation.transform(eyes).normalize();
		rotation.transform(previousEyes).normalize();
	}

	/**
	 * The player has gone over an edge of a planet drawn as a ball, where one map's axes are turned by {@code rotation} from the
	 * other's: what they see stays as it is.
	 *
	 * @param level whether that is only a turn about the vertical
	 */
	public static void goOver(LocalPlayer player, Quaternionf rotation, boolean level) {
		if (level && isUpright()) {
			Vector3f ahead = rotation.transform(new Vector3f(0, 0, 1));
			changedFrame = true;
			turnWhole(player, (float) Math.toDegrees(Math.atan2(-ahead.x, ahead.z)));
		} else {
			changeFrame(rotation);
		}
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

	/** Flying the player's own way, creative or with wings. */
	public static boolean flying(LocalPlayer player) {
		return player.getAbilities().flying || player.isFallFlying();
	}

	/**
	 * Near and over an edge, the view is held looking where it looks (asked for on 2026-12-07, after trying a
	 * lean over the edge): nothing pitches or turns it by itself, approaching the edge or crossing it (the
	 * crossing keeps it, as a tilt, see {@code ClientHandoff}). Only its roll follows where the player stands:
	 * over the 2 blocks round the boundary it is level with the up there ({@link Orientation#edgeUp}, between
	 * the two faces' ups), so walking along an edge the horizon turns as the feet go over it, and walking
	 * straight at one nothing turns at all (on the far side, the same spot is up in the new face's sky). Past
	 * the band, level with the new face, it is handed back to the yaw and pitch, upright, looking the same
	 * way. Looking (nearly) straight up or down there is no horizon to level: it stays held until they look
	 * away (then rolled level in about half a second), or go back over. Meanwhile the movement keys walk on the
	 * way they were walking when they crossed ({@link #walkingYaw}).
	 */
	private static boolean held;
	/** Where the player was at the last tick, and whether they have changed frame since: to tell a teleport. */
	private static Vec3 lastPosition = Vec3.ZERO;
	private static boolean changedFrame;
	/** Moved farther than this in a tick (blocks), not by changing frame, the player was teleported. */
	private static final double TELEPORTED = 8;
	/** Past the band round an edge, how fast a held view is rolled level, degrees a tick at most (a quarter turn in about half a second). */
	private static final float LEVELLING = 9;
	/**
	 * How far from straight up or down the view must look (the sine of it) before a held view is rolled level
	 * at all, and from how far fully: rolling a view that looks nearly straight up or down only spins what is
	 * in front of it.
	 */
	private static final float LEVEL_FROM = 0.15f, LEVEL_FULLY = 0.5f;
	/** Within this many degrees of level, a held view is level. */
	private static final float LEVEL = 0.05f;

	/**
	 * A tick of a held view (see {@link #held}): rolled about where it looks to level with {@code up} (in the
	 * band round an edge, by where the player stands, at once; past it, toward level over time), and once
	 * level with {@code up} straight up the map, handed back to the yaw and pitch, upright, looking the same way.
	 */
	private static void levelHeld(LocalPlayer player, Vector3f up, boolean byPosition) {
		Quaternionf view = Orientation.cameraRotation(player.getYRot(), player.getXRot(), new Quaternionf()).premul(tilt);
		Vector3f forward = Orientation.forwardOf(view, new Vector3f()), own = Orientation.upOf(view, new Vector3f());
		// How far from straight up or down it looks (the sine of the angle).
		float across = forward.cross(up, new Vector3f()).length();

		if (across < 0.01f) {
			return;
		}

		// Level: its up as near the up there as looking this way allows.
		Vector3f level = new Vector3f(forward).mul(-forward.dot(up)).add(up).normalize();
		float roll = (float) Math.toDegrees(Math.atan2(own.cross(level, new Vector3f()).dot(forward), own.dot(level)));
		float speed = Mth.clamp((across - LEVEL_FROM) / (LEVEL_FULLY - LEVEL_FROM), 0, 1) * (byPosition ? 180 : LEVELLING);

		if (Math.abs(roll) >= LEVEL && Math.abs(roll) > speed) {
			// A step toward level (none looking nearly straight up or down).
			if (speed > 0) {
				tilt.premul(new Quaternionf().rotationAxis((float) Math.toRadians(Math.copySign(speed, roll)), forward)).normalize();
			}

			return;
		}

		// Level by the end of this tick: the last of the roll is taken. Upright on a face, the view is handed
		// back to the yaw and pitch, looking the same way; how it looked at the last tick is kept, for drawing in
		// between. (Not otherwise: the yaw and pitch stay measured in the held frame, so flying goes on where it looks.)
		tilt.premul(new Quaternionf().rotationAxis((float) Math.toRadians(roll), forward)).normalize();

		if (up.y <= 0.99999f) {
			return;
		}

		handBack(player, forward);
		held = false;
	}

	/**
	 * A view level with the map's up, looking along {@code forward}, handed back to the yaw and pitch, upright, looking
	 * the same way; how it looked at the last tick is kept, for drawing in between.
	 */
	private static void handBack(LocalPlayer player, Vector3f forward) {
		Quaternionf before = Orientation.cameraRotation(player.yRotO, player.xRotO, new Quaternionf()).premul(previousTilt);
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
	}

	/**
	 * The yaw the movement keys go by on the ground: the player's own, or while the view is held over an edge,
	 * the way they were walking when they crossed it, folded over the edge (turned as they turn), so walking on
	 * goes on the same way. (Fixed at the crossing: worked out from the view each tick, which rolls as they go,
	 * it would wander.)
	 */
	public static float walkingYaw(LocalPlayer player) {
		return held && !free && isTilted() ? player.getYRot() + walkingTurn : player.getYRot();
	}

	/** While the view is held over an edge, how far the way the movement keys go is turned from the yaw (see walkingYaw). */
	private static float walkingTurn;

	/** Whether the view is held over an edge (see {@link #held}). */
	public static boolean heldOverEdge() {
		return held;
	}

	/** Crossed an edge with the view kept as it was (see {@link #held}): it stays held. */
	public static void holdOverEdge(float walkingYaw, float yaw) {
		held = isTilted();
		walkingTurn = Mth.wrapDegrees(walkingYaw - yaw);
	}

	/** Below the ground round about by more than this, in blocks, the view is not held over an edge. */
	private static final int HOLE = 2;

	/**
	 * Whether a place is down in a hole, a shaft or under an overhang: more than {@link #HOLE} blocks below the
	 * highest ground (leaves aside) within two blocks of it. There the boundary between faces runs through
	 * the rock round about, with no edge to go over, so the view is not held (digging straight down beside
	 * it, say, it stays straight).
	 */
	public static boolean inAHole(Level level, double x, double y, double z) {
		int bx = (int) Math.floor(x), bz = (int) Math.floor(z), highest = Integer.MIN_VALUE;

		for (int dx = -2; dx <= 2; dx++) {
			for (int dz = -2; dz <= 2; dz++) {
				highest = Math.max(highest, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx + dx, bz + dz));
			}
		}

		return y < highest - HOLE;
	}

	/**
	 * Which way from the feet the eyes are, this far from the last tick to this one. Normally straight up the map; tilted with
	 * the player; round an edge, by where the feet are (see {@link #eyes}); and, for a moment after landing on a face or
	 * crossing an edge riding something, easing over from where "up" used to be. Returns false when it is simply straight up.
	 */
	public static boolean eyeDirection(Vector3f out, float partialTick) {
		Minecraft minecraft = Minecraft.getInstance();

		if (minecraft.player == null || minecraft.getCameraEntity() != minecraft.player) {
			out.set(0, 1, 0);
		} else {
			previousEyes.lerp(eyes, partialTick, out);

			if (out.lengthSquared() < 1e-6f) {
				out.set(eyes);
			}

			out.normalize();
		}

		boolean leaning = out.y < 1 - 1e-7f;
		return CameraRoll.blendEyeDirection(out) || leaning;
	}

	/** Turns a direction worked out from the player's yaw and pitch into the direction it really is in their map. */
	public static Vec3 orient(Entity entity, Vec3 direction, float partialTick) {
		if (entity != Minecraft.getInstance().player) {
			return direction;
		}

		if (isUpright()) {
			return direction;
		}

		Quaternionf turn = at(partialTick, new Quaternionf());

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
