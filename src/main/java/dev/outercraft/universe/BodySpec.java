package dev.outercraft.universe;

import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.physics.GravityField;
import dev.outercraft.worldgen.StarGround;

/**
 * The fixed description of one celestial body: everything needed to regenerate it from scratch.
 *
 * <p>Deliberately free of Minecraft types so it can be unit-tested and sent to clients, which draw
 * far-away bodies from it without having their chunks.
 *
 * @param index stable number of this body within its system (its place in the system's list); with the system, decides
 *     where its maps live (see {@link PlotLayout} and {@link #number()})
 * @param name display name
 * @param halfWidth distance in blocks from the center to each face (the cube is twice this wide)
 * @param seed seed for this body's terrain
 * @param terrainAmplitude tallest hill / deepest valley in blocks relative to the nominal surface
 * @param kind star, planet or moon
 * @param orbit how it moves around its parent; null only for the star, which everything else circles
 * @param scale the world's size, chosen when it was made: 1 is the original sizes, and every size and
 *     distance in the system is that many times bigger (see {@link SystemGenerator})
 * @param influence radius of its region of influence (see {@link Universe#influenceRadius}), worked out
 *     by the {@link SystemGenerator} so that its moons fit; infinite for the star
 * @param mu its gravitational pull: acceleration times distance squared, in blocks³ per tick² (see
 *     {@link GravityField#usualMu}); kept with the body rather than worked out, so that stars can differ
 * @param spin how it turns about its own axis ({@link Spin})
 * @param orbits how far apart the system's bodies are, as a share of the usual, chosen when the world was
 *     made (see {@link WorldScale#ORBITS_DEFAULT}): the star's planets and the home moon that much nearer
 *     or farther, years the same
 * @param system which star system it is in: 0 for home, otherwise its star's number in the galaxy's catalog
 *     ({@link dev.outercraft.galaxy.Galaxy})
 * @param galaxy the seed of the galaxy its system is in ({@link dev.outercraft.galaxy.Galaxy#seedFor}): with the
 *     system, where its star's space is between the stars ({@link Interstellar})
 * @param twin for one of a pair of twin planets (Phase 9, {@link TwinPlanets}), the other's index; -1 for every other body.
 *     Of the two, the first's orbit goes round the star and the second's round the first; both really circle the middle
 *     they share ({@link Universe#stateOf(BodySpec, double, org.joml.Vector3d, org.joml.Vector3d)})
 */
public record BodySpec(int index, String name, int halfWidth, long seed, int terrainAmplitude, Kind kind, @Nullable Orbit orbit, double scale,
		double influence, double mu, Spin spin, double orbits, int system, long galaxy, int twin) {
	/** The most bodies one system can have, star included: each system has this many body numbers ({@link #number()}). */
	public static final int PER_SYSTEM = 32;

	/** A body that is not one of a pair of twin planets. */
	public BodySpec(int index, String name, int halfWidth, long seed, int terrainAmplitude, Kind kind, @Nullable Orbit orbit, double scale,
			double influence, double mu, Spin spin, double orbits, int system, long galaxy) {
		this(index, name, halfWidth, seed, terrainAmplitude, kind, orbit, scale, influence, mu, spin, orbits, system, galaxy, -1);
	}

	/** A body of the home system. */
	public BodySpec(int index, String name, int halfWidth, long seed, int terrainAmplitude, Kind kind, @Nullable Orbit orbit, double scale,
			double influence, double mu, Spin spin, double orbits) {
		this(index, name, halfWidth, seed, terrainAmplitude, kind, orbit, scale, influence, mu, spin, orbits, 0, 0);
	}

	public enum Kind {
		/** Gives light, cannot be landed on (it burns), has no face maps, only space around it. */
		STAR,
		PLANET,
		MOON
	}

	public BodySpec {
		if (index < 0 || index >= PER_SYSTEM) {
			throw new IllegalArgumentException("Body index must be from 0 to " + (PER_SYSTEM - 1) + ", got " + index);
		}

		if (system < 0) {
			throw new IllegalArgumentException("A system's number must not be negative");
		}

		// The star has no face maps, so the world's height does not limit it.
		if (kind == Kind.STAR ? halfWidth < 16 || halfWidth % 16 != 0 : false) {
			throw new IllegalArgumentException("The star's half-width must be a multiple of 16, at least 16, got " + halfWidth);
		} else if (kind != Kind.STAR) {
			PlotLayout.checkHalfWidth(halfWidth);
		}

		if (terrainAmplitude < 0 || terrainAmplitude > halfWidth / 2) {
			throw new IllegalArgumentException("Terrain amplitude must be between 0 and half the half-width");
		}

		if ((kind == Kind.STAR) != (orbit == null)) {
			throw new IllegalArgumentException("The star, and only the star, has no orbit");
		}

		if (!(scale >= WorldScale.MIN && scale <= WorldScale.MAX)) {
			throw new IllegalArgumentException("World size must be between " + WorldScale.MIN + " and " + WorldScale.MAX + ", got " + scale);
		}

		if (kind == Kind.STAR ? influence != Double.POSITIVE_INFINITY : !(influence > ceilingRadius(halfWidth))) {
			throw new IllegalArgumentException("A body's region of influence must reach past its ceiling (and the star's be infinite), got " + influence);
		}

		if (!(mu > 0) || !Double.isFinite(mu)) {
			throw new IllegalArgumentException("A body's pull must be positive, got " + mu);
		}

		if (!(orbits >= WorldScale.ORBITS_MIN && orbits <= WorldScale.ORBITS_MAX)) {
			throw new IllegalArgumentException("Orbit size must be between " + WorldScale.ORBITS_MIN + " and " + WorldScale.ORBITS_MAX + ", got " + orbits);
		}

		if (spin == null) {
			throw new IllegalArgumentException("A body needs a spin (Spin.NONE for none)");
		}

		if (twin != -1 && (kind != Kind.PLANET || twin == index || twin < 0 || twin >= PER_SYSTEM)) {
			throw new IllegalArgumentException("Only a planet has a twin, which is another planet of its system, got " + twin);
		}
	}

	/** A body with the usual pull for its kind and size ({@link GravityField#usualMu}) that does not turn: for tests and tools. */
	public BodySpec(int index, String name, int halfWidth, long seed, int terrainAmplitude, Kind kind, @Nullable Orbit orbit, double scale, double influence) {
		this(index, name, halfWidth, seed, terrainAmplitude, kind, orbit, scale, influence, GravityField.usualMu(kind, halfWidth, scale), Spin.NONE, 1);
	}

	/** A body with the usual region of influence for its kind and size (see {@link #usualInfluence}). */
	public BodySpec(int index, String name, int halfWidth, long seed, int terrainAmplitude, Kind kind, @Nullable Orbit orbit, double scale) {
		this(index, name, halfWidth, seed, terrainAmplitude, kind, orbit, scale, usualInfluence(kind, halfWidth));
	}

	/** A body in a world of the original size. */
	public BodySpec(int index, String name, int halfWidth, long seed, int terrainAmplitude, Kind kind, @Nullable Orbit orbit) {
		this(index, name, halfWidth, seed, terrainAmplitude, kind, orbit, 1);
	}

	/**
	 * The region of influence a body gets unless its moons need more: always room to orbit it, six
	 * ceilings for a planet and three for a moon; infinite for the star.
	 */
	public static double usualInfluence(Kind kind, int halfWidth) {
		return switch (kind) {
			case STAR -> Double.POSITIVE_INFINITY;
			case PLANET -> 6 * ceilingRadius(halfWidth);
			case MOON -> 3 * ceilingRadius(halfWidth);
		};
	}

	/** The same body, turning differently. */
	public BodySpec withSpin(Spin turning) {
		return new BodySpec(index, name, halfWidth, seed, terrainAmplitude, kind, orbit, scale, influence, mu, turning, orbits, system, galaxy, twin);
	}

	/** The same body in another star system. */
	public BodySpec inSystem(int number) {
		return new BodySpec(index, name, halfWidth, seed, terrainAmplitude, kind, orbit, scale, influence, mu, spin, orbits, number, galaxy, twin);
	}

	/** The same body with another name. */
	public BodySpec named(String newName) {
		return new BodySpec(index, newName, halfWidth, seed, terrainAmplitude, kind, orbit, scale, influence, mu, spin, orbits, system, galaxy, twin);
	}

	/** The same body with another seed for its ground and everything else that is its own. */
	public BodySpec withSeed(long newSeed) {
		return new BodySpec(index, name, halfWidth, newSeed, terrainAmplitude, kind, orbit, scale, influence, mu, spin, orbits, system, galaxy, twin);
	}

	/** The same planet as one of a pair of twins, the other being the body with this index. */
	public BodySpec withTwin(int other) {
		return new BodySpec(index, name, halfWidth, seed, terrainAmplitude, kind, orbit, scale, influence, mu, spin, orbits, system, galaxy, other);
	}

	/** The same body in a galaxy with this seed. */
	public BodySpec inGalaxy(long seed) {
		return new BodySpec(index, name, halfWidth, this.seed, terrainAmplitude, kind, orbit, scale, influence, mu, spin, orbits, system, seed, twin);
	}

	/** Whether it is one of a pair of twin planets, circling each other (Phase 9). */
	public boolean isTwin() {
		return twin >= 0;
	}

	/** Whether it is the second of a pair of twin planets: the one whose orbit goes round the other, not round the star. */
	public boolean isSecondTwin() {
		return twin >= 0 && orbit != null && orbit.parent() == twin;
	}

	/** The layout of the world it is in, which its size and orbit size decide. */
	public PlotLayout.Geometry geometry() {
		return PlotLayout.Geometry.of(scale, orbits);
	}

	/**
	 * Its number among every system's bodies: each system has a block of {@link #PER_SYSTEM} of them, home's first, so
	 * home's bodies are numbered as they always were. Where its maps are, and what saved data and the network call it.
	 */
	public int number() {
		return system * PER_SYSTEM + index;
	}

	/** The system of a body {@link #number()}. */
	public static int systemOf(int number) {
		return Math.floorDiv(number, PER_SYSTEM);
	}

	/** The place within its system of a body {@link #number()}. */
	public static int indexOf(int number) {
		return Math.floorMod(number, PER_SYSTEM);
	}

	/** Whether it is in the home system. */
	public boolean isHomeSystem() {
		return system == 0;
	}

	/** Whether it is Cradle, the home planet new players start on. */
	public boolean isCradle() {
		return system == 0 && index == SystemGenerator.HOME;
	}

	/** Whether it is Pebble, Cradle's moon. */
	public boolean isPebble() {
		return system == 0 && index == SystemGenerator.HOME_MOON;
	}

	/** A planet that does not move: for tests and tools that only care about one body's geometry. */
	public BodySpec(int index, String name, int halfWidth, long seed, int terrainAmplitude) {
		this(index, name, halfWidth, seed, terrainAmplitude, Kind.PLANET, new Orbit(Integer.MAX_VALUE, 1e9, 0, 0, 0, 0, 0));
	}

	public boolean isStar() {
		return kind == Kind.STAR;
	}

	/** Whether it has ground: six face maps that can be walked on. */
	public boolean hasSurface() {
		return kind != Kind.STAR;
	}

	/**
	 * Whether it has face maps with blocks in them, joined at their edges as a planet's are: a planet's or moon's, or
	 * a star's thin shell of lava sea (Phase 7d, {@link dev.outercraft.worldgen.StarGround}), where it fits.
	 */
	public boolean hasGround() {
		return kind != Kind.STAR || StarGround.fits(this);
	}

	/**
	 * Half-width of the hollow core: a weightless chamber where the six faces' pyramids meet, about an
	 * eighth of the body's width across and never less than 12 blocks, so that a body can be dug
	 * straight through (see {@link dev.outercraft.physics.BodyGravity#coreFade}).
	 */
	public int coreHalfWidth() {
		return Math.max(6, halfWidth / 8);
	}

	/** How far below the ceiling gravity starts fading from the game's own to orbital. */
	public static final double FADE_DEPTH = 48;

	/** How far below the ceiling building stops: halfway through the fade. */
	public static final double BUILD_DEPTH = 24;

	/**
	 * Distance from the center up to which the game's normal physics is left completely alone. Beyond
	 * it, normal physics gradually gives way to orbital physics, over the last {@value #FADE_DEPTH}
	 * blocks below the ceiling (never starting below the cube's corners). The build limit sits halfway
	 * through the fade, where gravity is about half the game's: the top of a tall tower feels light, a
	 * jump still comes back down in a second, and a strong thruster can climb from there into space.
	 */
	public double blendStartRadius() {
		return Math.max(ceilingRadius() - FADE_DEPTH, Math.sqrt(3) * halfWidth + 16);
	}

	/**
	 * Radius of the "ceiling": a sphere around the body. Inside it, things live in one of the six face
	 * maps; outside it, in the body's space frame, where motion is purely orbital. A sphere rather than
	 * a bigger cube so that a circular orbit just above it clears it all the way round. It clears the
	 * cube's corners by a margin that grows with the body.
	 */
	public double ceilingRadius() {
		return ceilingRadius(halfWidth);
	}

	/** {@link #ceilingRadius()} for a body of this half-width. */
	public static double ceilingRadius(double halfWidth) {
		return Math.sqrt(3) * halfWidth + 32 + Math.clamp(halfWidth, 64, 128);
	}

	/**
	 * How far out from its middle a planet or moon is alone: no other body's region of influence, a moon's or its twin's, begins
	 * nearer ({@link SystemGenerator#CLEARANCE}), nor does its own end there. (A star's planets are all much farther out.)
	 */
	public double aloneRadius() {
		return kind == Kind.STAR ? influence : Math.min(influence, ceilingRadius() + SystemGenerator.CLEARANCE * scale);
	}

	/**
	 * Blocks may only exist closer to the center than this. Kept well inside the ceiling, so that
	 * nothing in the space frame can ever bump into a block, and low enough that gravity there is still
	 * strong enough that jumping off the top of a tower does not leave you drifting.
	 */
	public double buildRadius() {
		return ceilingRadius() - BUILD_DEPTH;
	}

	/** For the star: closer than this, things catch fire. */
	public double scorchRadius() {
		return 3.0 * halfWidth;
	}

	/** For the star: closer than this, nothing survives. */
	public double burnRadius() {
		return 1.75 * halfWidth;
	}

	public FaceTransform faceTransform(CubeFace face) {
		return geometry().faceTransform(number(), face, halfWidth);
	}

	/**
	 * Transform for the space frame. Space has fixed axes, shared by every body's space (the body's own
	 * axes turn within them, see {@link Spin} and {@link Frame#plotToSpace}), laid out like the top face's
	 * map, so this is a top-face transform with a different origin; its "body" coordinates are space's
	 * axes about the body's center, and its {@code face()} and {@code ownsPlotCell} are meaningless. A star's is its
	 * place between the stars, a planet's or moon's its space plot ({@link PlotLayout}).
	 */
	public FaceTransform spaceTransform() {
		if (isStar()) {
			Vector3dc place = Interstellar.of(galaxy, scale, orbits).place(system);
			return new FaceTransform(CubeFace.POS_Y, (int) place.x(), (int) place.y(), (int) place.z());
		}

		int[] origin = geometry().spaceOrigin(system, index);
		return new FaceTransform(CubeFace.POS_Y, origin[0], origin[1], origin[2]);
	}

	public Frame frame(CubeFace face) {
		return new Frame(this, face);
	}

	public Frame spaceFrame() {
		return new Frame(this, null);
	}
}
