package dev.outercraft.api;

import java.util.Optional;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3f;

import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.environment.LocalDay;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.Orientation;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.SolarTime;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * OuterCraft's public API, for other mods: what a place in the universe is, as the game's own
 * coordinates cannot say. This class and the others in {@code dev.outercraft.api} are kept stable;
 * nothing else in OuterCraft is.
 *
 * <p>The universe is one dimension. Each face of each cube planet is laid out as a map of its own
 * (a flat strip of the dimension, with the game's usual up), and the space around each body and each
 * orbiting plot has one too. So a block's coordinates say nothing directly about where it is: the
 * methods here do. Each works on the client and the server, from any thread, and gives the usual
 * answer for a place outside the universe (any other dimension): up is up, nothing is in space, and
 * so on.
 *
 * <p>Directions are given in the axes of the map holding the place (the game's own x, y and z
 * there), unless they say otherwise.
 */
public final class OuterCraftApi {
	private static final Vec3 UP = new Vec3(0, 1, 0);

	private OuterCraftApi() {
	}

	/** Whether {@code level} is an OuterCraft universe (any world size). */
	public static boolean isUniverse(Level level) {
		return UniverseDimension.is(level);
	}

	/** Which body a place is at, and on which face, in space or on an orbiting plot; empty outside the universe. */
	public static Optional<Place> placeAt(Level level, Vec3 position) {
		return isUniverse(level) ? placeAt(UniverseDimension.of(level), position) : Optional.empty();
	}

	/**
	 * Which way is really up at a place, as a unit vector: straight up ({@code 0, 1, 0}) on and near a
	 * face's ground, as in the normal game, turning gradually toward "away from the body's center" high
	 * above it (as gravity does), and away from the body's center in its space.
	 */
	public static Vec3 up(Level level, Vec3 position) {
		return isUniverse(level) ? up(UniverseDimension.of(level), position) : UP;
	}

	/**
	 * Where a place given in a face's map really is: if it lies past the face's edge, on the
	 * neighboring face (in that face's map), and how directions turn going there. Empty unless the
	 * place is in a face's map.
	 */
	public static Optional<Crossing> across(Level level, Vec3 position) {
		return isUniverse(level) ? across(UniverseDimension.of(level), position) : Optional.empty();
	}

	/**
	 * Which way the star is from a place, as a unit vector; empty outside the universe and at the
	 * star itself. The star is in this direction from everywhere on a body (it is far off), whether
	 * or not the ground is in the way: the sky is the body's own, see {@link #localTime}.
	 */
	public static Optional<Vec3> starDirection(Level level, Vec3 position) {
		return isUniverse(level) ? starDirection(UniverseDimension.of(level), UniverseClock.time(level), position) : Optional.empty();
	}

	/**
	 * The time of day at a place, in the game's day ticks (0 to 24000, 6000 being noon): each place on a
	 * body has its own, from where the star is in its sky. Always noon in space. Outside the universe,
	 * the level's own time of day.
	 */
	public static double localTime(Level level, Vec3 position) {
		if (!isUniverse(level)) {
			return Math.floorMod(level.getDefaultClockTime(), 24000L);
		}

		return LocalDay.at(position.x, position.y, position.z, UniverseClock.time(level));
	}

	/** Whether a place is in space (around a body, or on an orbiting plot) rather than at a body's face. */
	public static boolean inSpace(Level level, Vec3 position) {
		return placeAt(level, position).map(place -> place.kind() != Place.Kind.SURFACE).orElse(false);
	}

	// ---- The same, for a given universe (also what the tests use) ----

	static Optional<Place> placeAt(Universe universe, Vec3 position) {
		Frame frame = universe.frameAt(position.x, position.y, position.z);

		if (frame == null) {
			return Optional.empty();
		}

		Vector3d p = frame.transform().plotToBody(new Vector3d(position.x, position.y, position.z), new Vector3d());
		Place.Kind kind = frame.isPlot() ? Place.Kind.ORBITING_PLOT : frame.isFace() ? Place.Kind.SURFACE : Place.Kind.SPACE;
		return Optional.of(new Place(frame.body().name(), frame.body().number(), frame.body().halfWidth(), kind, frame.isFace() ? direction(frame.face()) : null,
				frame.isPlot() ? frame.plot().name() : null, new Vec3(p.x, p.y, p.z)));
	}

	static Vec3 up(Universe universe, Vec3 position) {
		Frame frame = universe.frameAt(position.x, position.y, position.z);

		if (frame == null) {
			return UP;
		}

		Vector3f up = Orientation.targetUp(frame, position.x, position.y, position.z, false, new Vector3f());
		return new Vec3(up.x, up.y, up.z);
	}

	static Optional<Crossing> across(Universe universe, Vec3 position) {
		Frame frame = universe.frameAt(position.x, position.y, position.z);

		if (frame == null || !frame.isFace()) {
			return Optional.empty();
		}

		FaceTransform from = frame.transform();
		Vector3d p = from.plotToBody(new Vector3d(position.x, position.y, position.z), new Vector3d());
		CubeFace owner = CubeFace.owner(p.x, p.y, p.z);

		if (owner == frame.face()) {
			return Optional.of(new Crossing(position, direction(owner), false, new Matrix3d()));
		}

		FaceTransform to = frame.body().faceTransform(owner);
		Vector3d there = to.bodyToPlot(p, new Vector3d());
		float[] m = from.rotationTo(to).toColumnMajor3x3();
		Matrix3d turn = new Matrix3d(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8]);
		return Optional.of(new Crossing(new Vec3(there.x, there.y, there.z), direction(owner), true, turn));
	}

	static Optional<Vec3> starDirection(Universe universe, long t, Vec3 position) {
		Frame frame = universe.frameAt(position.x, position.y, position.z);

		if (frame == null || frame.body().isStar()) {
			return Optional.empty();
		}

		Vector3d sun = SolarTime.sunDirection(universe, frame.body(), t, new Vector3d());
		frame.directionFromSpace(sun, t, sun);
		return Optional.of(new Vec3(sun.x, sun.y, sun.z));
	}

	/** A face as the way it faces from the body's center, in the body's axes. */
	static Direction direction(CubeFace face) {
		return switch (face) {
			case POS_Y -> Direction.UP;
			case NEG_Y -> Direction.DOWN;
			case POS_X -> Direction.EAST;
			case NEG_X -> Direction.WEST;
			case POS_Z -> Direction.SOUTH;
			case NEG_Z -> Direction.NORTH;
		};
	}
}
