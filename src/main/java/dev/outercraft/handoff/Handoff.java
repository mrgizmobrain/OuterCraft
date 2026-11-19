package dev.outercraft.handoff;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;

/**
 * The math of moving something from one frame of a body to another: from one face's map to a
 * neighboring face's map when it crosses a cube edge, or between a face's map and the body's space
 * frame when it crosses the ceiling. Pure functions, no Minecraft types, so the client and the
 * server compute the same answer and it can be unit-tested.
 *
 * <p>The reference point is always an entity's <em>feet</em>. On arrival the entity is upright in the
 * new frame with its feet at the same physical spot, so its box pivots about its feet.
 */
public final class Handoff {
	/**
	 * How far past the 45-degree boundary the feet must be before the switch happens. Without this an
	 * entity standing exactly on an edge would flip between faces every tick.
	 */
	public static final double HYSTERESIS = 0.3;

	/** The same idea for the ceiling between the face maps and space. */
	public static final double CEILING_HYSTERESIS = 1.0;

	private Handoff() {
	}

	/**
	 * Which frame should hold an entity whose feet are at the given position in {@code here}'s plot.
	 * Returns {@code here} unless the feet are clearly inside another frame's region.
	 */
	public static Frame target(Frame here, double x, double y, double z) {
		BodySpec body = here.body();
		Vector3d b = here.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		double ceiling = body.ceilingRadius();
		double height = b.length();

		if (body.isStar()) {
			return here;
		}

		if (here.isSpace()) {
			return height < ceiling - CEILING_HYSTERESIS ? body.frame(CubeFace.owner(b.x, b.y, b.z)) : here;
		}

		if (height > ceiling + CEILING_HYSTERESIS) {
			return body.spaceFrame();
		}

		CubeFace face = targetFace(here.face(), b);
		return face == here.face() ? here : body.frame(face);
	}

	/** Fraction of a region of influence by which it has to be crossed before the switch happens. */
	public static final double INFLUENCE_HYSTERESIS = 0.01;

	/**
	 * {@link #target(Frame, double, double, double)}, plus moving between bodies: out of a body's
	 * region of influence into its parent's space, or into a child's region from its parent's space.
	 *
	 * @param t universe time in game ticks
	 */
	public static Frame target(Universe universe, Frame here, double x, double y, double z, double t) {
		Frame next = target(here, x, y, z);

		if (next.id() != here.id() || !here.isSpace()) {
			return next;
		}

		BodySpec body = here.body();
		Vector3d p = here.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		BodySpec parent = universe.parent(body);

		if (parent != null && p.length() > Universe.influenceRadius(body) * (1 + INFLUENCE_HYSTERESIS)) {
			return parent.spaceFrame();
		}

		Vector3d child = new Vector3d();

		for (BodySpec moon : universe.children(body)) {
			universe.relativeState(moon, body, t, child, null);

			if (p.distance(child) < Universe.influenceRadius(moon) * (1 - INFLUENCE_HYSTERESIS)) {
				return moon.spaceFrame();
			}
		}

		return here;
	}

	/**
	 * {@link #compute(Frame, Frame, double, double, double, double, double, double, float, float)} for
	 * any two frames, including two different bodies' space frames. Bodies do not spin, so between
	 * bodies only position and velocity change; the view direction stays as it is.
	 *
	 * @param t universe time in game ticks
	 */
	public static Result compute(Universe universe, Frame from, Frame to, double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch, double t) {
		if (from.body() == to.body()) {
			return compute(from, to, x, y, z, vx, vy, vz, yaw, pitch);
		}

		Vector3d offset = new Vector3d(), drift = new Vector3d();
		universe.relativeState(from.body(), to.body(), t, offset, drift);
		Vector3d position = from.transform().plotToBody(new Vector3d(x, y, z), new Vector3d()).add(offset);
		to.transform().bodyToPlot(position, position);
		return new Result(to, position.x, position.y, position.z, vx + drift.x, vy + drift.y, vz + drift.z, yaw, pitch);
	}

	/**
	 * How far short of the switch to another face feet must come to rest to count as staying put (see
	 * {@link #turnsBackTo}).
	 */
	public static final double SETTLE_MARGIN = 0.2;

	/**
	 * The face that feet resting at the given position in {@code here}'s plot would be switched to, or
	 * come within {@link #SETTLE_MARGIN} of being switched to; null if they would stay. Asked of the spot
	 * a crossing player would come to rest on, before letting them cross (see the client's handoff).
	 */
	public static @Nullable CubeFace turnsBackTo(Frame here, double x, double y, double z) {
		if (here.isSpace()) {
			return null;
		}

		Vector3d b = here.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		CubeFace owner = CubeFace.owner(b.x, b.y, b.z);
		boolean leaves = owner != here.face() && Math.abs(b.get(owner.axis())) - Math.abs(b.get(here.face().axis())) > HYSTERESIS - SETTLE_MARGIN;
		return leaves ? owner : null;
	}

	/** The face-to-face part of {@link #target}, ignoring the ceiling. */
	public static CubeFace targetFace(BodySpec body, CubeFace here, double x, double y, double z) {
		return targetFace(here, body.faceTransform(here).plotToBody(new Vector3d(x, y, z), new Vector3d()));
	}

	private static CubeFace targetFace(CubeFace here, Vector3d b) {
		CubeFace owner = CubeFace.owner(b.x, b.y, b.z);

		if (owner == here) {
			return here;
		}

		double alongOwner = Math.abs(b.get(owner.axis()));
		double alongHere = Math.abs(b.get(here.axis()));
		return alongOwner - alongHere > HYSTERESIS ? owner : here;
	}

	/** Where an entity ends up, how fast it is moving and which way it looks, after a handoff. */
	public record Result(Frame to, double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch) {
	}

	public static Result compute(Frame from, Frame to, double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch) {
		FaceTransform a = from.transform(), b = to.transform();
		Rot90 rotation = a.rotationTo(b);
		Vector3d position = a.plotToPlot(b, new Vector3d(x, y, z), new Vector3d());
		Vector3d velocity = rotation.apply(new Vector3d(vx, vy, vz), new Vector3d());
		Vector3d look = rotation.apply(lookVector(yaw, pitch), new Vector3d());
		return new Result(to, position.x, position.y, position.z, velocity.x, velocity.y, velocity.z, yawOf(look), pitchOf(look));
	}

	public static Result compute(BodySpec body, CubeFace from, CubeFace to, double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch) {
		return compute(body.frame(from), body.frame(to), x, y, z, vx, vy, vz, yaw, pitch);
	}

	/** Minecraft's view direction for a yaw and pitch in degrees. */
	public static Vector3d lookVector(float yaw, float pitch) {
		double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
		return new Vector3d(-Math.sin(y) * Math.cos(p), -Math.sin(p), Math.cos(y) * Math.cos(p));
	}

	public static float yawOf(Vector3d look) {
		// Looking straight up or down has no meaningful yaw; atan2(0, 0) gives 0, which is fine.
		return (float) Math.toDegrees(Math.atan2(-look.x, look.z));
	}

	public static float pitchOf(Vector3d look) {
		return (float) Math.toDegrees(-Math.asin(Math.max(-1, Math.min(1, look.y / look.length()))));
	}
}
