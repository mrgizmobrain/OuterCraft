package dev.outercraft.universe;

import dev.outercraft.galaxy.Galaxy;
import dev.outercraft.galaxy.GalaxyShape;

/**
 * What a system's star gives all its planets together (Phase 8, the generators' middle layer): its kind, temperature,
 * brightness and mass from the galaxy's catalog, and from where it is in the galaxy how rich in metals it is and how
 * old ({@link Galaxy#metals}, {@link Galaxy#age}). Pure math, so server and client agree.
 *
 * @param kind        the star's kind
 * @param temperature its surface temperature, kelvin
 * @param luminosity  its brightness, the sun's
 * @param mass        its mass, the sun's
 * @param metals      how rich in metals its system is, home's being 1
 * @param age         how old it is, billions of years
 */
public record SystemTraits(Galaxy.Kind kind, double temperature, double luminosity, double mass, double metals, double age) {
	/** Home's star: the sun. */
	public static final SystemTraits HOME = new SystemTraits(Galaxy.Kind.YELLOW_DWARF, 5772, 1, 1, 1, Galaxy.HOME_AGE);

	/** Below this age (billions of years) a system is young: its worlds more volcanic, their life thin or not yet begun. */
	static final double YOUNG = 1;
	/** Above this age a system is old: its worlds quieter, their life richer where it can live. */
	static final double OLD = 6;
	/** How far out (Cradle's orbit being 1) a star like the sun has locked its planets' spin: out to the hot worlds. */
	static final double LOCKING_REACH = 0.4;

	/** A system of the galaxy's catalog, in a galaxy of this shape. */
	public static SystemTraits of(Galaxy.StarSystem star, GalaxyShape shape) {
		return new SystemTraits(star.kind(), star.temperature(), star.luminosity(), star.mass(), Galaxy.metals(shape, star), Galaxy.age(shape, star));
	}

	/**
	 * A galaxy's arrival system (number 0), whose star is always a sun: home's in the home galaxy; in another galaxy as
	 * rich in metals as its place there makes it.
	 */
	public static SystemTraits arrival(GalaxyShape shape, int galaxy) {
		if (galaxy == 0) {
			return HOME;
		}

		Galaxy.StarSystem sun = new Galaxy.StarSystem(0, 0, 0, 0, Galaxy.Kind.YELLOW_DWARF, 5772, 1, 1);
		return new SystemTraits(sun.kind(), sun.temperature(), sun.luminosity(), sun.mass(), Galaxy.metals(shape, sun), Galaxy.age(shape, sun));
	}

	/** How young it is, 0 to 1: 1 just formed, 0 from {@link #YOUNG} on. */
	public double youth() {
		return Math.clamp(1 - age / YOUNG, 0, 1);
	}

	/** How old it is, 0 to 1: 0 up to {@link #OLD}, 1 at twice that. */
	public double oldness() {
		return Math.clamp((age - OLD) / OLD, 0, 1);
	}

	/**
	 * How far out (Cradle's orbit being 1, as {@link PlanetType#warmth} measures) its pull has locked a planet's spin,
	 * so it keeps one face to its star: farther round a heavier star, which pulls harder, as round a red dwarf its warm
	 * worlds, close in, are all locked.
	 */
	public double lockingReach() {
		return LOCKING_REACH * Math.cbrt(mass);
	}
}
