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
		if (here.isPlot()) {
			return here;
		}

		// A star's ground is a thin shell over its cube, out to {@link StarGround#SHELL} above it (Phase 7d).
		if (body.isStar()) {
			if (!dev.outercraft.worldgen.StarGround.fits(body)) {
				return here;
			}

			double top = body.halfWidth() + dev.outercraft.worldgen.StarGround.SHELL;

			if (here.isSpace()) {
				body.spin().toBody(b, t, b);
				return CubeFace.height(b.x, b.y, b.z) < top - CEILING_HYSTERESIS ? body.frame(CubeFace.owner(b.x, b.y, b.z)) : here;
			}

			if (CubeFace.height(b.x, b.y, b.z) > top + CEILING_HYSTERESIS) {
				return body.spaceFrame();
			}

			CubeFace face = targetFace(here.face(), b);
			return face == here.face() ? here : body.frame(face);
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

	/** Moving more than this many blocks in a tick through space, the whole path is checked for crossings ({@link #sweep}). */
	public static final double SWEEP_FROM = 4;

	/** Which frame something should now be in, and where in the frame it is now in (where it crossed, or where it is). */
	public record Arrival(Frame to, double x, double y, double z) {
	}

	/**
	 * Where something that moved this tick from (x0, y0, z0) to (x, y, z) in {@code here}'s plot should
	 * be now: if it went fast through space, the first crossing on the way ({@link #sweep}), at the point
	 * where it crossed; otherwise {@link #target(Universe, Frame, double, double, double, double)} at the
	 * end, as always. A start too far from the end to be one tick's movement at this speed (it was
	 * teleported, or has just crossed) is ignored.
	 *
	 * @param speed its speed this tick, blocks per tick
	 */
	public static Arrival arrive(Universe universe, Frame here, double x0, double y0, double z0, double x, double y, double z, double speed, double t) {
		double dx = x - x0, dy = y - y0, dz = z - z0, moved = Math.sqrt(dx * dx + dy * dy + dz * dz);

		if (here.isSpace() && moved > SWEEP_FROM && moved <= 2 * speed + 8) {
			Crossing crossing = sweep(universe, here, x0, y0, z0, x, y, z, t);

			if (crossing != null) {
				return new Arrival(crossing.to(), x0 + crossing.along() * dx, y0 + crossing.along() * dy, z0 + crossing.along() * dz);
			}
		}

		return new Arrival(target(universe, here, x, y, z, t), x, y, z);
	}

	/** A crossing found along a path: into which frame, and how far along the path (0 at its start, 1 at its end). */
	public record Crossing(Frame to, double along) {
	}

	/**
	 * The first crossing on the straight path from (x0, y0, z0) to (x, y, z) in a space frame's plot, for
	 * something moving so fast it could pass a crossing within one tick: down through the body's
	 * ceiling, or into a moon's or planet's region of influence, or into an orbiting plot's reach. Out
	 * in space nothing limits speed, so looking only at where a tick ends could skip a moon's whole
	 * region, or end the tick deep inside a planet. Null if the path meets none of them (or does not
	 * start in a space frame); then {@link #target(Universe, Frame, double, double, double, double)} at
	 * its end decides, as for anything slow.
	 *
	 * @param t universe time in game ticks (moons and plots are taken as standing still during the tick)
	 */
	public static @Nullable Crossing sweep(Universe universe, Frame here, double x0, double y0, double z0, double x, double y, double z, double t) {
		if (!here.isSpace()) {
			return null;
		}

		BodySpec body = here.body();
		FaceTransform transform = here.transform();
		Vector3d from = transform.plotToBody(new Vector3d(x0, y0, z0), new Vector3d());
		Vector3d step = transform.plotToBody(new Vector3d(x, y, z), new Vector3d()).sub(from);
		Vector3d center = new Vector3d();
		double first = Double.POSITIVE_INFINITY;
		Frame into = null;

		if (!body.isStar()) {
			double along = entry(from, step, center.zero(), body.ceilingRadius() - CEILING_HYSTERESIS - 0.01);

			if (along < first) {
				first = along;
				Vector3d at = from.fma(along, step, new Vector3d());
				body.spin().toBody(at, t, at);
				into = body.frame(CubeFace.owner(at.x, at.y, at.z));
			}
		} else if (dev.outercraft.worldgen.StarGround.fits(body)) {
			// Into the star's shell, a cube turned as the star has.
			Vector3d spunFrom = body.spin().toBody(new Vector3d(from), t, new Vector3d());
			Vector3d spunTo = body.spin().toBody(new Vector3d(from).add(step), t, new Vector3d());
			double along = boxEntry(spunFrom, spunTo.sub(spunFrom), body.halfWidth() + dev.outercraft.worldgen.StarGround.SHELL - CEILING_HYSTERESIS - 0.01);

			if (along < first) {
				first = along;
				Vector3d at = spunFrom.fma(along, spunTo, new Vector3d());
				into = body.frame(CubeFace.owner(at.x, at.y, at.z));
			}
		}

		for (OrbitingPlot plot : universe.plotsAround(body)) {
			double along = entry(from, step, plot.offset(body, t, center), plot.reach() - PLOT_HYSTERESIS - 0.01);

			if (along < first) {
				first = along;
				into = Frame.of(body, plot);
			}
		}

		for (BodySpec child : universe.children(body)) {
			universe.relativeState(child, body, t, center, null);
			double along = entry(from, step, center, Universe.influenceRadius(child) * (1 - INFLUENCE_HYSTERESIS) - 0.01);

			if (along < first) {
				first = along;
				into = child.spaceFrame();
			}
		}

		return into == null ? null : new Crossing(into, first);
	}

	/**
	 * How far along the path {@code from + along * step} (0 to 1) it first goes into the ball, or
	 * infinity if it does not (or starts inside it already).
	 */
	public static double entry(Vector3d from, Vector3d step, Vector3d center, double radius) {
		double ox = from.x - center.x, oy = from.y - center.y, oz = from.z - center.z;
		double a = step.lengthSquared(), b = 2 * (ox * step.x + oy * step.y + oz * step.z), c = ox * ox + oy * oy + oz * oz - radius * radius;

		if (a == 0 || c <= 0) {
			return Double.POSITIVE_INFINITY;
		}

		double discriminant = b * b - 4 * a * c;

		if (discriminant < 0) {
			return Double.POSITIVE_INFINITY;
		}

		double along = (-b - Math.sqrt(discriminant)) / (2 * a);
		return along >= 0 && along <= 1 ? along : Double.POSITIVE_INFINITY;
	}

	/**
	 * How far along the path {@code from + along * step} (0 to 1) it first goes into the cube of this
	 * half-width round the origin, or infinity if it does not (or starts inside it already).
	 */
	public static double boxEntry(Vector3d from, Vector3d step, double half) {
		if (Math.abs(from.x) < half && Math.abs(from.y) < half && Math.abs(from.z) < half) {
			return Double.POSITIVE_INFINITY;
		}

		double near = 0, far = 1;
		double[] o = {from.x, from.y, from.z}, d = {step.x, step.y, step.z};

		for (int axis = 0; axis < 3; axis++) {
			if (Math.abs(d[axis]) < 1e-12) {
				if (Math.abs(o[axis]) >= half) {
					return Double.POSITIVE_INFINITY;
				}

				continue;
			}

			double a = (-half - o[axis]) / d[axis], b = (half - o[axis]) / d[axis];
			near = Math.max(near, Math.min(a, b));
			far = Math.min(far, Math.max(a, b));

			if (near > far) {
				return Double.POSITIVE_INFINITY;
			}
		}

		return near;
	}

	/** What lies ahead on a straight line, and how far. */
	public record Ahead(String name, double distance) {
	}

	/**
	 * The first thing a straight line from a point in a space frame (or a weightless plot) runs into:
	 * the body's ground (its ceiling, roughly), one of its moons' or planets' regions, or an orbiting
	 * plot. Null if nothing; for a pilot's readout, so they know when to start slowing down.
	 */
	public static @Nullable Ahead ahead(Universe universe, Frame here, double x, double y, double z, double vx, double vy, double vz, double t) {
		double speed = Math.sqrt(vx * vx + vy * vy + vz * vz);

		if (speed < 1e-6 || here.isFace()) {
			return null;
		}

		BodySpec body = here.body();
		Vector3d from = here.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());

		if (here.isPlot()) {
			// Out of a cluster, along its parent's space.
			from.add(here.plot().offset(body, t, new Vector3d()));
		}

		// A path as long as the whole system is across, as a step (entry finds along it, 0 to 1).
		double length = 1e7;
		Vector3d step = here.transform().directionToBody(new Vector3d(vx, vy, vz), new Vector3d()).mul(length / speed);
		Vector3d center = new Vector3d();
		double first = Double.POSITIVE_INFINITY;
		String name = null;

		if (!body.isStar()) {
			double along = entry(from, step, center.zero(), body.ceilingRadius());

			if (along < first) {
				first = along;
				name = body.name();
			}
		}

		for (OrbitingPlot plot : universe.plotsAround(body)) {
			if (here.isPlot() && plot == here.plot()) {
				continue;
			}

			double along = entry(from, step, plot.offset(body, t, center), plot.reach());

			if (along < first) {
				first = along;
				name = plot.name();
			}
		}

		for (BodySpec child : universe.children(body)) {
			universe.relativeState(child, body, t, center, null);
			double along = entry(from, step, center, child.ceilingRadius());

			if (along < first) {
				first = along;
				name = child.name();
			}
		}

		return name == null ? null : new Ahead(name, first * length);
	}

	/**
	 * Whether something could have gone straight from one frame to the other: neighboring faces, a face
	 * and its own body's space, a body's space and its parent's or child's space, an orbiting plot and
	 * the space of the body it goes round, or a face and the one on the far side of the body (through
	 * its hollow core). Never anything else and an orbiting plot.
	 */
	public static boolean plausible(Universe universe, Frame from, Frame to) {
		if (from.isPlot() || to.isPlot()) {
			return from.body() == to.body() && (from.isSpace() || to.isSpace());
		}

		if (from.body() != to.body()) {
			return from.isSpace() && to.isSpace() && (universe.parent(from.body()) == to.body() || universe.parent(to.body()) == from.body());
		}

		if (from.id() == to.id()) {
			return false;
		}

		// Opposite faces too: through the hollow core.
		return true;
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

	/**
	 * Sticky frames (2026-12-02): a player standing on something, or about to land on something close
	 * below, keeps the gravity of the face whose map they are in past the boundary, up to this many blocks
	 * past it, so a cave, a pit or a corner of three faces that the boundary runs through can be walked
	 * without "down" turning underfoot. (See the client's handoff.)
	 */
	public static final double STICKY_LIMIT = 8;

	/**
	 * How far, in blocks, feet at the given position in {@code here}'s plot are past the boundary with
	 * {@code there} (negative short of it): how much nearer {@code there}'s side of the cube than {@code here}'s
	 * they are, which is what {@link #HYSTERESIS} is measured by.
	 */
	public static double pastBoundary(Frame here, CubeFace there, double x, double y, double z) {
		Vector3d b = here.transform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		return Math.abs(b.get(there.axis())) - Math.abs(b.get(here.face().axis()));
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

	/**
	 * A direction in one face's map folded over the edge into a neighboring face's map, as something kept
	 * upright on the ground (a boat) goes over it: level stays level, and the way across the edge toward
	 * it becomes the way on away from it; along the edge, and up, are as the quarter turn has them. (The
	 * quarter turn alone would turn going across the edge into going straight down.) Between faces that
	 * share no edge it is the quarter turn.
	 */
	public static Vector3d fold(Frame from, Frame to, Vector3d direction, Vector3d out) {
		Rot90 rotation = from.transform().rotationTo(to.transform());
		// Toward the edge in the first map is the second face's up; on away from it in the second map is
		// opposite the first face's up.
		Vector3d toward = rotation.inverse().apply(new Vector3d(0, 1, 0), new Vector3d());
		Vector3d away = rotation.apply(new Vector3d(0, 1, 0), new Vector3d()).negate();

		if (Math.abs(toward.y) > 0.5) {
			return rotation.apply(direction, out);
		}

		double across = direction.dot(toward), up = direction.y;
		Vector3d along = new Vector3d(direction).fma(-across, toward);
		along.y = 0;
		rotation.apply(along, out);
		return out.fma(across, away).add(0, up, 0);
	}

	/** {@link #compute(Frame, Frame, double, double, double, double, double, double, float, float)} for something kept upright (a boat): its speed and heading {@link #fold}ed instead of turned. */
	public static Result computeUpright(Frame from, Frame to, double x, double y, double z, double vx, double vy, double vz, float yaw, float pitch) {
		Result turned = compute(from, to, x, y, z, vx, vy, vz, yaw, pitch);
		Vector3d velocity = fold(from, to, new Vector3d(vx, vy, vz), new Vector3d());
		Vector3d look = fold(from, to, lookVector(yaw, pitch), new Vector3d());
		return new Result(to, turned.x(), turned.y(), turned.z(), velocity.x, velocity.y, velocity.z, yawOf(look), pitchOf(look));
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
