package dev.outercraft.universe;

import java.util.List;

import org.jspecify.annotations.Nullable;
import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * The phase of the moon in a body's sky, worked out from where things really are rather than from a
 * calendar: how much of the companion's sunlit half faces the body, and whether that is growing.
 *
 * <p>A planet's companion is its first moon; a moon's companion is its planet (seen from the moon,
 * the planet goes through phases too); twin planets are each other's. Other bodies have no phase of their own.
 *
 * <p>Phases are numbered as the game numbers them: 0 full, 1 waning gibbous, 2 third quarter,
 * 3 waning crescent, 4 new, 5 waxing crescent, 6 first quarter, 7 waxing gibbous.
 */
public final class MoonPhases {
	public static final int FULL = 0;
	public static final int NEW = 4;
	public static final int COUNT = 8;

	private MoonPhases() {
	}

	/** The body whose phases are seen from {@code body}, or null. */
	public static @Nullable BodySpec companion(Universe universe, BodySpec body) {
		if (body.kind() == BodySpec.Kind.MOON) {
			return universe.parent(body);
		}

		if (body.isTwin()) {
			return universe.twin(body);
		}

		List<BodySpec> moons = universe.children(body);
		return body.isStar() || moons.isEmpty() ? null : moons.getFirst();
	}

	/**
	 * How far round its cycle the companion is, seen from the body: 0 new (beside the star), 0.25 first
	 * quarter, 0.5 full (opposite the star), 0.75 third quarter. NaN if there is no companion.
	 */
	public static double cycle(Universe universe, BodySpec body, double t) {
		BodySpec companion = companion(universe, body);

		if (companion == null) {
			return Double.NaN;
		}

		Vector3d sun = SolarTime.sunDirection(universe, body, t, new Vector3d());
		Vector3d toCompanion = new Vector3d();
		universe.relativeState(companion, body, t, toCompanion, null);
		return cycle(sun, toCompanion);
	}

	/**
	 * The cycle from the directions to the star and to the companion: the angle from the star to the
	 * companion, measured round the system's axis the way bodies go round.
	 */
	static double cycle(Vector3dc sun, Vector3dc toCompanion) {
		Vector3dc k = Ecliptic.NORMAL;
		Vector3d s = new Vector3d(k).mul(-sun.dot(k)).add(sun);
		Vector3d c = new Vector3d(k).mul(-toCompanion.dot(k)).add(toCompanion);
		double angle = Math.atan2(k.dot(s.cross(c, new Vector3d())), s.dot(c));
		double turns = angle / (2 * Math.PI);
		return turns - Math.floor(turns);
	}

	/** The game's phase number (see the class description) for a point of the cycle. */
	public static int phase(double cycle) {
		return Math.floorMod(NEW + (int) Math.round(cycle * COUNT), COUNT);
	}

	/** The game's phase number seen from a body, or -1 if it has no companion. */
	public static int phase(Universe universe, BodySpec body, double t) {
		double cycle = cycle(universe, body, t);
		return Double.isNaN(cycle) ? -1 : phase(cycle);
	}
}
