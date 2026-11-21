package dev.outercraft.handoff;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.OrbitingPlot;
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
	 * Which frame should hold an entity whose feet are at the given position in {@code here}'s plot at
	 * time {@code t}. Returns {@code here} unless the feet are clearly inside another frame's region.
	 * Coming down out of space, the face below depends on how far the body has turned.
	 */
	public static Frame target(Frame here, double x, double y, double z, double t) {
		BodySpec body = here.body();
		Vector3d b = here.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		double ceiling = body.ceilingRadius();
		double height = b.length();

		// Nothing crosses out of an orbiting plot here (only between its parent's space and it, by region).
		if (body.isStar() || here.isPlot()) {
			return here;
		}

		if (here.isSpace()) {
			if (height >= ceiling - CEILING_HYSTERESIS) {
				return here;
			}

			body.spin().toBody(b, t, b);
			return body.frame(CubeFace.owner(b.x, b.y, b.z));
		}

		if (height > ceiling + CEILING_HYSTERESIS) {
			return body.spaceFrame();
		}

		CubeFace face = targetFace(here.face(), b);
		return face == here.face() ? here : body.frame(face);
	}

	/** Fraction of a region of influence by which it has to be crossed before the switch happens. */
	public static final double INFLUENCE_HYSTERESIS = 0.01;

	/** How far past an orbiting plot's reach, in blocks, something has to be to go in or come out. */
	public static final double PLOT_HYSTERESIS = 2.0;

	/**
	 * {@link #target(Frame, double, double, double)}, plus moving between bodies: out of a body's
	 * region of influence into its parent's space, or into a child's region from its parent's space.
	 * Also into and out of orbiting plots: from a body's space into one going round it, within its
	 * reach, and back out past it.
	 *
	 * @param t universe time in game ticks
	 */
	public static Frame target(Universe universe, Frame here, double x, double y, double z, double t) {
		if (here.isPlot()) {
			Vector3d fromMiddle = here.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
			return fromMiddle.length() > here.plot().reach() + PLOT_HYSTERESIS ? here.body().spaceFrame() : here;
		}

		Frame next = target(here, x, y, z, t);

		if (next.id() != here.id() || !here.isSpace()) {
			return next;
		}

		BodySpec body = here.body();
		Vector3d p = here.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		BodySpec parent = universe.parent(body);

		if (parent != null && p.length() > Universe.influenceRadius(body) * (1 + INFLUENCE_HYSTERESIS)) {
			return parent.spaceFrame();
		}

		Vector3d middle = new Vector3d();

		for (OrbitingPlot plot : universe.plotsAround(body)) {
			if (p.distance(plot.offset(body, t, middle)) < plot.reach() - PLOT_HYSTERESIS) {
				return Frame.of(body, plot);
			}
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
	 * Whether something could have gone straight from one frame to the other: neighboring faces, a face
	 * and its own body's space, a body's space and its parent's or child's space, or an orbiting plot
	 * and the space of the body it goes round. Never a face and the one on the far side of the planet,
	 * and never anything else and an orbiting plot.
	 */
	public static boolean plausible(Universe universe, Frame from, Frame to) {
		if (from.isPlot() || to.isPlot()) {
			return from.body() == to.body() && (from.isSpace() || to.isSpace());
		}

		if (from.body() != to.body()) {
			return from.isSpace() && to.isSpace() && (universe.parent(from.body()) == to.body() || universe.parent(to.body()) == from.body());
		}

		if (from.id() == to.id() || from.body().isStar()) {
			return false;
		}

		return from.isSpace() || to.isSpace() || from.face() != to.face().opposite();
	}

	/**
	 * {@link #compute(Frame, Frame, double, double, double, double, double, double, float, float, double)}
	 * for any two frames, including two different bodies' space frames. Every body's space shares the
	 * same axes, so between bodies only position and velocity change; the view direction stays as it is.
	 *
	 * @param t universe time in game ticks
	 */
	public static Result compute(Universe universe, Frame from, Frame to, double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch, double t) {
		if (from.body() == to.body()) {
			return compute(from, to, x, y, z, vx, vy, vz, yaw, pitch, t);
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
		if (!here.isFace()) {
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

	/**
	 * Moving between two faces of the same body: a quarter turn, the same at any moment. (Between a
	 * face and space, use the version that takes the time.)
	 */
	public static Result compute(Frame from, Frame to, double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch) {
		if (from.isFace() != to.isFace()) {
			throw new IllegalArgumentException("Moving between a face and space depends on the time: " + from + " to " + to);
		}

		FaceTransform a = from.transform(), b = to.transform();
		Rot90 rotation = a.rotationTo(b);
		Vector3d position = a.plotToPlot(b, new Vector3d(x, y, z), new Vector3d());
		Vector3d velocity = rotation.apply(new Vector3d(vx, vy, vz), new Vector3d());
		Vector3d look = rotation.apply(lookVector(yaw, pitch), new Vector3d());
		return new Result(to, position.x, position.y, position.z, velocity.x, velocity.y, velocity.z, yawOf(look), pitchOf(look));
	}

	/**
	 * Moving between two frames of the same body at time {@code t}. Between faces it is a quarter turn.
	 * Between a face and space it is the body's turn at that moment ({@link dev.outercraft.universe.Spin}), and the ground's own
	 * speed is added on the way out (and taken off on the way in): something standing still on a
	 * turning planet is really moving with it, and leaves it at that speed.
	 */
	public static Result compute(Frame from, Frame to, double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch, double t) {
		if (from.isFace() && to.isFace()) {
			return compute(from, to, x, y, z, vx, vy, vz, yaw, pitch);
		}

		Vector3d position = new Vector3d(x, y, z), velocity = new Vector3d(vx, vy, vz), look = lookVector(yaw, pitch);
		toSpace(from, position, velocity, look, t);
		fromSpace(to, position, velocity, look, t);
		return new Result(to, position.x, position.y, position.z, velocity.x, velocity.y, velocity.z, yawOf(look), pitchOf(look));
	}

	/** Turns a position in a frame's plot, a velocity and a direction into offset, velocity and direction in space's axes, in place. */
	private static void toSpace(Frame frame, Vector3d position, Vector3d velocity, Vector3d look, double t) {
		frame.plotToSpace(position, t, position);
		frame.directionToSpace(velocity, t, velocity);
		frame.directionToSpace(look, t, look);

		if (frame.isFace()) {
			velocity.add(frame.body().spin().groundVelocity(position, new Vector3d()));
		} else if (frame.isPlot()) {
			velocity.add(frame.plot().velocity(frame.body(), t, new Vector3d()));
		}
	}

	/** The opposite of {@link #toSpace}. */
	private static void fromSpace(Frame frame, Vector3d position, Vector3d velocity, Vector3d look, double t) {
		if (frame.isFace()) {
			velocity.sub(frame.body().spin().groundVelocity(position, new Vector3d()));
		} else if (frame.isPlot()) {
			velocity.sub(frame.plot().velocity(frame.body(), t, new Vector3d()));
		}

		frame.spaceToPlot(position, t, position);
		frame.directionFromSpace(velocity, t, velocity);
		frame.directionFromSpace(look, t, look);
	}

	/**
	 * The turn taking directions in {@code from}'s plot to directions in {@code to}'s plot at time
	 * {@code t}: what the view has to be turned by when something moves from one to the other.
	 */
	public static Matrix3d turn(Frame from, Frame to, double t, Matrix3d out) {
		Matrix3d toPlot = to.fromSpace(t, new Matrix3d());
		return from.fromSpace(t, out).transpose().mulLocal(toPlot);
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
