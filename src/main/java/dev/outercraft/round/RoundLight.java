package dev.outercraft.round;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import dev.outercraft.universe.SolarTime;

/**
 * What time of day it looks like at each place of a planet shown as a ball (Phase 10): by how high the star stands over it there, so
 * that day turns to night along the ground, and slowly for whoever walks. In the middle of each face that is the face's own time; the
 * game's rules (monsters, sleeping, crops) keep to that all over the face.
 */
public final class RoundLight {
	/** How high the star stands at noon in the middle of a face, as a sine: planets turn about their cube's diagonal. */
	public static final double NOON = Math.sqrt(2.0 / 3);
	/**
	 * When, in the evening, the game's sky light starts to go, and when it is as dark as it gets (day ticks); mornings are the same the
	 * other way round. The ground is lit by lightmaps at {@link #HOURS} times evenly from the one to the other: the shaders have the
	 * same numbers ({@code shaders/include/round_light.glsl}).
	 */
	public static final int DUSK = 11270, DARK = 13140, HOURS = 6;

	private RoundLight() {
	}

	/** The time of day of one of those lightmaps, the first by day. */
	public static long hour(int lightmap) {
		return DUSK + (long) (DARK - DUSK) * lightmap / (HOURS - 1);
	}

	/**
	 * Which way is up for that, where this is the way out of the ball and there is so much of it, 0 to 1 (its picture's amount): with none of it that of
	 * the cube's face, and near an edge between the two ones'. ({@code ocr_upThere} in the shaders' {@code round_light.glsl}.)
	 */
	public static Vector3d up(Vector3dc way, double amount) {
		Vector3d up = new Vector3d(way);
		return amount == 1 ? up : up.set(eighth(way.x()), eighth(way.y()), eighth(way.z())).normalize().lerp(way, amount).normalize();
	}

	private static double eighth(double x) {
		double squared = x * x;
		return squared * squared * squared * x * Math.abs(x);
	}

	/** The time of day (ticks from sunrise) it looks like where the star stands this high (a sine), in the evening or in the morning. */
	public static double ticks(double height, boolean evening) {
		double past = Math.acos(Math.clamp(height / NOON, -1, 1)) / (2 * Math.PI) * SolarTime.DAY;
		return SolarTime.wrap(SolarTime.NOON + (evening ? past : -past));
	}

	/** Likewise where up is this way and the star that way, in the planet's axes. */
	public static double ticks(Vector3dc up, Vector3dc sun) {
		double there = SolarTime.dayTicks(up, sun);
		return ticks(up.dot(sun), there >= SolarTime.NOON && there < SolarTime.MIDNIGHT);
	}
}
