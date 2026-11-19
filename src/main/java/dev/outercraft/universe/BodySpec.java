package dev.outercraft.universe;

import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

/**
 * The fixed description of one celestial body: everything needed to regenerate it from scratch.
 *
 * <p>Deliberately free of Minecraft types so it can be unit-tested and sent to clients, which draw
 * far-away bodies from it without having their chunks.
 *
 * @param index stable number of this body; decides where its maps live (see {@link PlotLayout})
 * @param name display name
 * @param halfWidth distance in blocks from the center to each face (the cube is twice this wide)
 * @param seed seed for this body's terrain
 * @param terrainAmplitude tallest hill / deepest valley in blocks relative to the nominal surface
 * @param kind star, planet or moon
 * @param orbit how it moves around its parent; null only for the star, which everything else circles
 */
public record BodySpec(int index, String name, int halfWidth, long seed, int terrainAmplitude, Kind kind, @Nullable Orbit orbit) {
	public enum Kind {
		/** Gives light, cannot be landed on (it burns), has no face maps, only space around it. */
		STAR,
		PLANET,
		MOON
	}

	public BodySpec {
		if (index < 0) {
			throw new IllegalArgumentException("Body index must not be negative");
		}

		PlotLayout.checkHalfWidth(halfWidth);

		if (terrainAmplitude < 0 || terrainAmplitude > halfWidth / 2) {
			throw new IllegalArgumentException("Terrain amplitude must be between 0 and half the half-width");
		}

		if ((kind == Kind.STAR) != (orbit == null)) {
			throw new IllegalArgumentException("The star, and only the star, has no orbit");
		}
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

	/** Half-width of the solid, indestructible core that hides the point where the six faces' pyramids meet. */
	public int coreHalfWidth() {
		return Math.max(4, halfWidth / 8);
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
		return Math.sqrt(3) * halfWidth + 32 + Math.clamp(halfWidth, 64, 128);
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
		return PlotLayout.faceTransform(index, face, halfWidth);
	}

	/**
	 * Transform for the space frame. Space uses the body's own axes, exactly like the top face's map,
	 * so this is a top-face transform with a different origin; its {@code face()} and
	 * {@code ownsPlotCell} are meaningless.
	 */
	public FaceTransform spaceTransform() {
		return new FaceTransform(CubeFace.POS_Y, PlotLayout.spaceOriginX(index), PlotLayout.SPACE_ORIGIN_Y, PlotLayout.spaceOriginZ(index));
	}

	public Frame frame(CubeFace face) {
		return new Frame(this, face);
	}

	public Frame spaceFrame() {
		return new Frame(this, null);
	}
}
