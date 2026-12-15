package dev.outercraft.universe;

import org.joml.Vector3d;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.GravityField;

/**
 * A block frame in orbit: a patch of blocks that goes round a body on a fixed orbit, without turning,
 * with nothing pulling on what is inside it: the asteroid belt's clusters of rock round the star, and
 * satellites and space stations round the planets.
 *
 * <p>Each has a plot of its own in the world at normal block heights (see {@link PlotLayout}), with
 * the same axes as every body's space, centered on the middle of the dimension's height. Anything
 * within {@link #reach} of its middle belongs to it; blocks can only be within {@link #buildRadius}.
 *
 * @param index which one it is within its system; with the system, places its plot (see {@link #number()})
 * @param name what it is called, as it is typed in commands
 * @param orbit its path round the body it orbits ({@link Orbit#parent})
 * @param reach how far from its middle it holds things, in blocks
 * @param seed where its contents come from
 * @param scale the world's size
 * @param system which star system it is in (see {@link BodySpec#system})
 */
public record OrbitingPlot(int index, String name, Kind kind, Orbit orbit, int reach, long seed, double scale, int system) {
	/** The most orbiting plots one system can have: each system has this many plot numbers ({@link #number()}). */
	public static final int PER_SYSTEM = 64;

	/** One of the home system's. */
	public OrbitingPlot(int index, String name, Kind kind, Orbit orbit, int reach, long seed, double scale) {
		this(index, name, kind, orbit, reach, seed, scale, 0);
	}

	public enum Kind {
		/** One of an asteroid belt's clusters of rock. */
		ASTEROIDS,
		/** A space station round a planet: a sealed hub with air, an airlock and solar arms (see {@code Stations}). */
		STATION,
		/** A satellite round a planet: a small box of iron with solar panels and spare parts inside. */
		SATELLITE
	}

	public OrbitingPlot {
		if (index < 0 || index >= PER_SYSTEM || reach < 16 || system < 0) {
			throw new IllegalArgumentException("Not an orbiting plot: index " + index + ", reach " + reach + ", system " + system);
		}
	}

	/** The same plot in another star system. */
	/** The same plot with another name. */
	public OrbitingPlot named(String newName) {
		return new OrbitingPlot(index, newName, kind, orbit, reach, seed, scale, system);
	}

	public OrbitingPlot inSystem(int number) {
		return new OrbitingPlot(index, name, kind, orbit, reach, seed, scale, number);
	}

	/** Its number among every system's orbiting plots, home's first (see {@link BodySpec#number()}). */
	public int number() {
		return system * PER_SYSTEM + index;
	}

	/** How far from its middle a cluster reaches at a world size: 160 blocks at 1x, in proportion, kept inside the world's height. */
	public static int reachFor(double scale) {
		return (int) Math.clamp(16 * Math.round(10 * scale), 96, PlotLayout.Geometry.of(scale).maxOrbitingReach());
	}

	/** Whether it is built from a blueprint, a station or satellite (see {@code Stations}), not an asteroid cluster. */
	public boolean built() {
		return kind == Kind.STATION || kind == Kind.SATELLITE;
	}

	/** The body it goes round. */
	public int parent() {
		return orbit.parent();
	}

	/** How far from its middle blocks may be: the rest of its reach is room to come and go. */
	public int buildRadius() {
		return reach - Math.max(32, reach / 4);
	}

	/** Whether nothing pulls on what is inside it. A turning station might one day not be. */
	public boolean isWeightless() {
		return true;
	}

	/** Between its plot's coordinates and offsets from its middle, in space's axes (it does not turn). */
	public FaceTransform transform() {
		PlotLayout.Geometry g = PlotLayout.Geometry.of(scale);
		return new FaceTransform(CubeFace.POS_Y, g.orbitingOriginX(number()), g.orbitingCenterY(), g.orbitingOriginZ(number()));
	}

	/** Where its middle is relative to the body it orbits at time {@code t}. */
	public Vector3d offset(BodySpec parent, double t, Vector3d out) {
		orbit.stateAt(GravityField.mu(parent), t, out, null);
		return out;
	}

	/** How fast it moves relative to the body it orbits at time {@code t}. */
	public Vector3d velocity(BodySpec parent, double t, Vector3d out) {
		orbit.stateAt(GravityField.mu(parent), t, null, out);
		return out;
	}
}
