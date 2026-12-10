package dev.outercraft.universe;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

/**
 * One coordinate frame of a body: one of its six face maps (where the blocks are), the block-free
 * space around it (where things fall and orbit), or the plot of something orbiting it with blocks of
 * its own ({@link OrbitingPlot}, such as a cluster of the asteroid belt).
 *
 * <p>A face map turns with its body ({@link Spin}); space does not, and neither do orbiting plots,
 * which share space's axes and only move along their orbit. Going from one frame to another
 * therefore depends on the moment.
 *
 * @param face the face whose map this is, or null for space and orbiting plots
 * @param plot the orbiting plot this is, or null
 */
public record Frame(BodySpec body, @Nullable CubeFace face, @Nullable OrbitingPlot plot) {
	/** {@link #id()} of every space frame; face frames use the face's ordinal. */
	public static final int SPACE_ID = 6;

	/** {@link #id()} of an orbiting plot is this plus the plot's index. */
	public static final int PLOT_ID_BASE = 7;

	/** A face map, or for a null face, the body's space. */
	public Frame(BodySpec body, @Nullable CubeFace face) {
		this(body, face, null);
	}

	/** The frame of an orbiting plot going round {@code parent}. */
	public static Frame of(BodySpec parent, OrbitingPlot plot) {
		return new Frame(parent, null, plot);
	}

	/** The body's own space, with no blocks. */
	public boolean isSpace() {
		return face == null && plot == null;
	}

	/** One of the body's face maps, standing on which is standing on the body. */
	public boolean isFace() {
		return face != null;
	}

	/** An orbiting plot's frame. */
	public boolean isPlot() {
		return plot != null;
	}

	/** An orbiting plot where nothing pulls on anything (see {@link OrbitingPlot#isWeightless}). */
	public boolean isWeightless() {
		return plot != null && plot.isWeightless();
	}

	/** Small number identifying this frame among its body's frames, for sending over the network. */
	public int id() {
		return plot != null ? PLOT_ID_BASE + plot.index() : face == null ? SPACE_ID : face.ordinal();
	}

	/** The frame of {@code body} with the given {@link #id()}, or null if there is none. */
	public static @Nullable Frame byId(BodySpec body, int id) {
		if (id == SPACE_ID) {
			return new Frame(body, null);
		}

		return id >= 0 && id < SPACE_ID ? new Frame(body, CubeFace.ALL[id]) : null;
	}

	/** {@link #byId(BodySpec, int)}, orbiting plots included: one that goes round {@code body}. */
	public static @Nullable Frame byId(Universe universe, BodySpec body, int id) {
		if (id < PLOT_ID_BASE) {
			return byId(body, id);
		}

		OrbitingPlot plot = universe.own(body).plot(id - PLOT_ID_BASE);
		return plot != null && plot.parent() == body.index() ? of(body, plot) : null;
	}

	/**
	 * Converts between this frame's world ("plot") coordinates and the body's own coordinates (for space,
	 * space's axes about the body's center; for an orbiting plot, space's axes about its own middle).
	 */
	public FaceTransform transform() {
		return plot != null ? plot.transform() : face == null ? body.spaceTransform() : body.faceTransform(face);
	}

	/**
	 * A position in this frame's plot, as an offset from the body's center in space's axes (the axes
	 * every body's space shares) at time {@code t}. A face map turns with its body; space does not, and
	 * an orbiting plot moves along its orbit. Arguments may alias.
	 */
	public Vector3d plotToSpace(Vector3dc plot, double t, Vector3d out) {
		transform().plotToBody(plot, out);

		if (this.plot != null) {
			return out.add(this.plot.offset(body, t, new Vector3d()));
		}

		return face == null ? out : body.spin().toSpace(out, t, out);
	}

	/** The opposite of {@link #plotToSpace}. Arguments may alias. */
	public Vector3d spaceToPlot(Vector3dc offset, double t, Vector3d out) {
		if (plot != null) {
			out.set(offset).sub(plot.offset(body, t, new Vector3d()));
		} else if (face != null) {
			body.spin().toBody(offset, t, out);
		} else {
			out.set(offset);
		}

		return transform().bodyToPlot(out, out);
	}

	/** A direction in this frame's plot, in space's axes at time {@code t}. Arguments may alias. */
	public Vector3d directionToSpace(Vector3dc direction, double t, Vector3d out) {
		transform().directionToBody(direction, out);
		return face == null ? out : body.spin().toSpace(out, t, out);
	}

	/** A direction in space's axes, in this frame's plot at time {@code t}. Arguments may alias. */
	public Vector3d directionFromSpace(Vector3dc direction, double t, Vector3d out) {
		if (face != null) {
			body.spin().toBody(direction, t, out);
		} else {
			out.set(direction);
		}

		return transform().directionToPlot(out, out);
	}

	/** The turn taking directions in space's axes to directions in this frame's plot at time {@code t}. */
	public Matrix3d fromSpace(double t, Matrix3d out) {
		float[] m = transform().face().bodyToLocal().toColumnMajor3x3();
		Matrix3d bodyToPlot = new Matrix3d(m[0], m[1], m[2], m[3], m[4], m[5], m[6], m[7], m[8]);

		if (face == null) {
			return out.set(bodyToPlot);
		}

		// Space to body is the body's turn undone.
		return body.spin().toSpace(t, out).transpose().mulLocal(bodyToPlot);
	}

	/** Where this frame's middle is relative to the body's center at time {@code t}: an orbiting plot's place on its orbit, otherwise nothing. */
	public Vector3d originInSpace(double t, Vector3d out) {
		return plot == null ? out.zero() : plot.offset(body, t, out);
	}

	public String friendlyName() {
		return plot != null ? plot.name() : face == null ? "space" : face.friendlyName();
	}
}
