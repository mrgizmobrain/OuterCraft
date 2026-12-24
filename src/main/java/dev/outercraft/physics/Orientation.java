package dev.outercraft.physics;

import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;

/**
 * Which way is "up" for something high above a body, and how to keep a viewpoint upright as that
 * changes. Pure math.
 *
 * <p>On and near the ground, up is the map's own up (+y), as in the normal game. In space it is the
 * direction away from the body's center. In between it turns gradually from one to the other, by
 * the same measure that blends the physics ({@link GravityField#blend}). The result is that the
 * planet is always beneath your feet, and that nothing snaps when you pass between a face's map and
 * space.
 *
 * <p>A viewpoint's <em>tilt</em> is the rotation that takes the map's axes to the viewpoint's own
 * (its "up" is the tilt applied to +y). The player's ordinary yaw and pitch are then measured inside
 * that tilted frame.
 */
public final class Orientation {
	/** Up-direction changes smaller than this (radians, per tick) are followed exactly. */
	private static final float SNAP = (float) Math.toRadians(2);

	/** Larger changes (taking off, landing, teleporting) are closed by this fraction each tick. */
	private static final float EASE = 0.25f;

	private static final float ALIGNED = 1e-4f;

	private Orientation() {
	}

	/**
	 * The up direction at a position in a frame's plot, in that plot's own axes.
	 *
	 * @param onGround things standing on something are always upright in the map, however high they are
	 */
	public static Vector3f targetUp(Frame frame, double x, double y, double z, boolean onGround, Vector3f out) {
		if (frame.isPlot()) {
			// Nothing to stand on or orbit: no up but the plot's own (and nothing steers toward it, see steers).
			return out.set(0, 1, 0);
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		double blend = !frame.isFace() ? 1 : onGround ? 0 : GravityField.blend(frame.body(), p.x, p.y, p.z);

		if (blend <= 0 || p.lengthSquared() < 1e-9) {
			return out.set(0, 1, 0);
		}

		frame.transform().directionToPlot(p.normalize(), p);
		return out.set(p.x * blend, 1 - blend + p.y * blend, p.z * blend).normalize();
	}

	/** How far either side of the boundary between two faces the view is held and rolled by where the player is, in blocks (see {@link #edgeUp}). */
	public static final double EDGE_LEAN = 1;

	/**
	 * Near a boundary between faces, the up the view is rolled level with, looking where it looks (see
	 * {@code PlayerOrientation.held}; 2 blocks across in all, one either side, since 2026-12-07): as if the
	 * cube's edges were rounded, it turns smoothly from one face's up to the next's as the feet go from
	 * {@link #EDGE_LEAN} blocks short of the boundary to as far past it, halfway at the boundary itself, and
	 * where three faces meet, between all three. Gravity still turns a quarter turn at once, at the crossing.
	 * It is the same physical direction whichever face's map it is asked in, so the view is unchanged by the
	 * crossing itself. (Underground the boundary runs through the rock, with no edge to go over: whoever asks tells that by
	 * the blocks there, see {@code PlayerOrientation.inAHole}. Until 2026-12-23 the seed's ground told it here, so where
	 * the ground at an edge had been dug away nothing leaned.)
	 *
	 * @param out set to the up there, in the frame's plot's axes
	 * @return false (leaving {@code out} alone) where there is none: anywhere but a face, and away from boundaries
	 */
	public static boolean edgeUp(Frame frame, double x, double y, double z, Vector3f out) {
		if (!frame.isFace()) {
			return false;
		}

		Vector3d b = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		double most = Math.max(Math.abs(b.x), Math.max(Math.abs(b.y), Math.abs(b.z)));

		if (most < 1e-6) {
			return false;
		}

		Vector3d up = new Vector3d();
		int sharing = 0;

		for (int axis = 0; axis < 3; axis++) {
			double behind = Math.abs(b.get(axis)) - most;
			// Each face's share: all of it for the face whose ground this is most, rising from nothing
			// EDGE_LEAN short of the boundary to all of it at the boundary (squared, to start gently).
			double t = Math.clamp((behind + EDGE_LEAN) / EDGE_LEAN, 0, 1), share = t * t;
			sharing += share > 0 ? 1 : 0;
			up.setComponent(axis, Math.signum(b.get(axis)) * share);
		}

		// Only one face's: no lean.
		if (sharing < 2 || up.lengthSquared() < 1e-12) {
			return false;
		}

		frame.transform().directionToPlot(up.normalize(), up);
		out.set((float) up.x, (float) up.y, (float) up.z).normalize();
		return true;
	}

	/** How far the way the eyes are may turn in a tick and be followed exactly (radians): more than it does under someone running over an edge. */
	static final float EYES_FOLLOW = (float) Math.toRadians(25);
	/** Farther off than that, the eyes swing over: gathering speed by this much a tick, */
	private static final float EYES_GATHER = (float) Math.toRadians(10);
	/** and slowing down to this share of what is left, and never less than this. */
	private static final float EYES_SLOW = 0.5f, EYES_LEAST = (float) Math.toRadians(3);

	/**
	 * A tick of the way from the feet to the eyes, turned toward where it should be: followed exactly while that turns no faster
	 * than under someone running over an edge ({@link #edgeUp}), and where it is suddenly somewhere else (crossing through a
	 * tunnel, flying over an edge at speed) swung over in about a third of a second.
	 *
	 * @param eyes turned; a unit long
	 * @param swing what the last tick returned
	 * @return how far it swung (radians), or 0 when it is there
	 */
	public static float swingEyes(Vector3f eyes, Vector3fc target, float swing) {
		float angle = eyes.angle(target);

		if (angle < ALIGNED || swing <= 0 && angle <= EYES_FOLLOW) {
			eyes.set(target);
			return 0;
		}

		float step = Math.min(angle, Math.min(swing + EYES_GATHER, angle * EYES_SLOW + EYES_LEAST));

		if (step >= angle - ALIGNED) {
			eyes.set(target);
			return 0;
		}

		Vector3f axis = eyes.cross(target, new Vector3f());

		if (axis.lengthSquared() < 1e-10f) {
			// Exactly opposite: over any axis square to it.
			axis.set(Math.abs(eyes.x) < 0.9f ? 1 : 0, 0, Math.abs(eyes.x) < 0.9f ? 0 : 1).cross(eyes);
		}

		eyes.rotateAxis(step, axis.normalize().x, axis.y, axis.z).normalize();
		return step;
	}

	/** Whether anything turns a player's "up" in this frame: not where they are weightless, where whichever way they face is as good as any. */
	public static boolean steers(Frame frame) {
		return !frame.isWeightless();
	}

	/** Out to this many times a body's ceiling (and the star's heat), the body gives an up; beyond, nothing does. */
	public static final double REFERENCE_REACH = 2;

	/**
	 * How far from a body's middle it gives an up (asked for on 2026-12-01): twice its ceiling, and for the
	 * star twice as far as its heat reaches. Farther out its gravity still pulls, but the view is free and
	 * stays turned however it is, as where nothing pulls at all.
	 */
	public static double referenceRadius(BodySpec body) {
		return REFERENCE_REACH * (body.isStar() ? Math.max(body.ceilingRadius(), body.scorchRadius()) : body.ceilingRadius());
	}

	/**
	 * Whether anything turns a player's "up" at a place in this frame: not where they are weightless (in a body's hollow core
	 * too, which has no up or down, as asteroids have none: asked for on 2026-12-21), nor out in a body's space beyond
	 * {@link #referenceRadius} of it.
	 */
	public static boolean steers(Frame frame, double x, double y, double z) {
		if (!steers(frame) || BodyGravity.inCore(frame, x, y, z)) {
			return false;
		}

		if (!frame.isSpace()) {
			return true;
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		return p.length() <= referenceRadius(frame.body());
	}

	/**
	 * Turns {@code tilt} so that its up moves toward {@code targetUp}, by the shortest route and
	 * without spinning it about its own up (so a view keeps facing the way it was). Small differences
	 * are closed at once; large ones over several calls.
	 *
	 * @return true once the tilt's up is the target
	 */
	public static boolean steer(Quaternionf tilt, Vector3fc targetUp) {
		Vector3f up = tilt.transform(new Vector3f(0, 1, 0));
		float angle = up.angle(targetUp);

		if (angle < ALIGNED) {
			return true;
		}

		float step = angle <= SNAP ? angle : Math.min(angle, Math.max(SNAP, angle * EASE));
		Vector3f axis = up.cross(targetUp, new Vector3f());

		if (axis.lengthSquared() < 1e-10f) {
			// Exactly opposite: any axis square to "up" will do.
			tilt.transform(axis.set(1, 0, 0));
		}

		tilt.premul(new Quaternionf().rotationAxis(step, axis.normalize())).normalize();
		return step == angle;
	}

	/** Whether the tilt's up is the map's up, i.e. the tilt is at most a turn about the vertical. */
	public static boolean isUpright(Quaternionfc tilt) {
		return tilt.x() * tilt.x() + tilt.z() * tilt.z() < 1e-9f;
	}

	/**
	 * For an upright tilt, the angle in degrees it turns about the vertical. An upright tilt can be
	 * dropped altogether by subtracting this from the player's yaw: the view is exactly the same.
	 */
	public static float turnAboutVertical(Quaternionfc tilt) {
		double degrees = Math.toDegrees(2 * Math.atan2(tilt.y(), tilt.w()));
		// A rotation and the same rotation plus a whole turn are stored differently; report the smaller.
		return (float) (degrees - 360 * Math.round(degrees / 360));
	}

	// Free turning, while weightless. There the whole view is one rotation, the camera's (from its own
	// axes, -x left, +y up and -z forward as the game's camera has them, to the map's), turned about its
	// own axes with no limit. Yaw and pitch are then just the way it looks, for the game and the server,
	// and the tilt is whatever is left over: a roll about the way it looks.

	/** The camera's rotation for a yaw and pitch in degrees, as the game works it out (Camera.setRotation). */
	public static Quaternionf cameraRotation(float yaw, float pitch, Quaternionf out) {
		return out.rotationYXZ((float) Math.PI - (float) Math.toRadians(yaw), (float) -Math.toRadians(pitch), 0);
	}

	/** Which way a view looks: the camera's forward (its own -z), in the map's axes. */
	public static Vector3f forwardOf(Quaternionfc view, Vector3f out) {
		return view.transform(out.set(0, 0, -1));
	}

	/** A view's own up, in the map's axes. */
	public static Vector3f upOf(Quaternionfc view, Vector3f out) {
		return view.transform(out.set(0, 1, 0));
	}

	/**
	 * Turns a view about its own axes, as the mouse does: right by {@code yaw} degrees about its own up,
	 * then down by {@code pitch} degrees about its own left-right axis. Nothing stops at straight up or
	 * down: carry on and the view goes over.
	 */
	public static Quaternionf turn(Quaternionf view, float yaw, float pitch) {
		return view.rotateY((float) -Math.toRadians(yaw)).rotateX((float) -Math.toRadians(pitch)).normalize();
	}

	/** Rolls a view about the way it looks, to the right by {@code degrees} (to the left if negative). */
	public static Quaternionf roll(Quaternionf view, float degrees) {
		return view.rotateZ((float) -Math.toRadians(degrees)).normalize();
	}

	/** The yaw and pitch, in degrees, of a direction in the map, as the game measures them. */
	public static float[] yawAndPitch(Vector3fc direction) {
		double length = direction.length();
		float yaw = (float) Math.toDegrees(Math.atan2(-direction.x(), direction.z()));
		float pitch = (float) Math.toDegrees(-Math.asin(Math.clamp(direction.y() / length, -1, 1)));
		return new float[] {yaw, pitch};
	}

	/** The tilt that, with this yaw and pitch, makes up exactly this view: {@code view} = tilt × camera rotation. */
	public static Quaternionf tiltFor(Quaternionfc view, float yaw, float pitch, Quaternionf out) {
		return out.set(view).mul(cameraRotation(yaw, pitch, new Quaternionf()).conjugate()).normalize();
	}

	/** The most a folded view's pitch is allowed: short of straight up or down, where yaw means nothing. */
	public static final float FOLDED_PITCH = 89;

	/**
	 * Splits a freely turned view back into a tilt and a yaw and pitch, the way it is kept everywhere
	 * but weightless, without changing what it shows. The yaw and pitch are measured from a frame whose
	 * up is {@code up}, so the tilt left over is little more than a roll about the way it looks, which
	 * steering ({@link #steer}) then levels out.
	 *
	 * @param tiltOut set to the tilt
	 * @return the yaw and pitch, in degrees, the pitch within {@link #FOLDED_PITCH}
	 */
	public static float[] fold(Quaternionfc view, Vector3fc up, Quaternionf tiltOut) {
		Quaternionf upright = new Quaternionf().rotationTo(new Vector3f(0, 1, 0), up);
		Vector3f forward = upright.conjugate(new Quaternionf()).transform(forwardOf(view, new Vector3f()));
		float[] look = yawAndPitch(forward);
		look[1] = Math.clamp(look[1], -FOLDED_PITCH, FOLDED_PITCH);
		tiltFor(view, look[0], look[1], tiltOut);
		return look;
	}
}
