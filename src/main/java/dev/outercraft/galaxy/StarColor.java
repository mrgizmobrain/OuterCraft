package dev.outercraft.galaxy;

import org.joml.Vector3f;

import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Universe;

/**
 * The color of a star's light, from how hot its surface is (Phase 7b): what a body of that temperature glows, as a
 * tint against home's star, so that Lantern looks just as it always has, a red dwarf's light is orange-red, and a
 * blue giant's blue-white. The brightest of the three colors is always 1: brightness is left to what it tints.
 */
public final class StarColor {
	private static final Vector3f WHITE = new Vector3f(1);

	private StarColor() {
	}

	/** The tint of a system's star's light. */
	public static Vector3f tint(Universe system) {
		if (system.isHome()) {
			return new Vector3f(WHITE);
		}

		Universe home = system.systemFor(0);
		return tint(system.starSystem().temperature(), home == null ? 5772 : home.starSystem().temperature());
	}

	/** The tint of the light of the star of a body's system ({@link Universe#system}, as known here). */
	public static Vector3f tint(BodySpec body) {
		if (body.isHomeSystem()) {
			return new Vector3f(WHITE);
		}

		Universe system = Universe.system(body.system());
		return system == null ? new Vector3f(WHITE) : tint(system);
	}

	/** The tint of a star this hot (kelvin) against one as hot as home's. */
	public static Vector3f tint(double temperature, double homeTemperature) {
		Vector3f color = glow(temperature).div(glow(homeTemperature));
		return color.div(Math.max(color.x, Math.max(color.y, color.z)));
	}

	/** What a black body this hot looks like, each color 0 to 1 (a fit to the colors of the Planckian locus, good from 1,000 to 40,000 kelvin). */
	static Vector3f glow(double temperature) {
		double t = Math.clamp(temperature, 1000, 40_000) / 100;
		double r = t <= 66 ? 255 : 329.698727446 * Math.pow(t - 60, -0.1332047592);
		double g = t <= 66 ? 99.4708025861 * Math.log(t) - 161.1195681661 : 288.1221695283 * Math.pow(t - 60, -0.0755148492);
		double b = t >= 66 ? 255 : t <= 19 ? 0 : 138.5177312231 * Math.log(t - 10) - 305.0447927307;
		// Never quite none of a color, so that one star's tint against another's stays finite.
		return new Vector3f((float) Math.clamp(r / 255, 0.02, 1), (float) Math.clamp(g / 255, 0.02, 1), (float) Math.clamp(b / 255, 0.02, 1));
	}
}
