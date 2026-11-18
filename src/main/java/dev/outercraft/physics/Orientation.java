package dev.outercraft.physics;

import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import dev.outercraft.universe.Frame;

/**
 * Which way is "up" for something high above a body, and how to keep a viewpoint upright as that
 * changes. Pure maths.
 *
 * <p>On and near the ground, up is the map's own up (+y), as in the normal game. In space it is the
 * direction away from the body's centre. In between it turns gradually from one to the other, by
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
		Vector3d p = frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		double blend = frame.isSpace() ? 1 : onGround ? 0 : GravityField.blend(frame.body(), p.x, p.y, p.z);

		if (blend <= 0 || p.lengthSquared() < 1e-9) {
			return out.set(0, 1, 0);
		}

		frame.transform().directionToPlot(p.normalize(), p);
		return out.set(p.x * blend, 1 - blend + p.y * blend, p.z * blend).normalize();
	}

	/**
	 * Turns {@code tilt} so that its up moves towards {@code targetUp}, by the shortest route and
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
}
