package dev.outercraft.universe;

import org.joml.Matrix3d;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

/**
 * One coordinate frame of a body: either one of its six face maps (where the blocks are), or the
 * block-free space around it (where things fall and orbit).
 *
 * <p>A face map turns with its body ({@link Spin}); space keeps fixed axes, shared by every body's
 * space. Going from one to the other therefore depends on the moment.
 *
 * @param face the face whose map this is, or null for the space frame
 */
public record Frame(BodySpec body, @Nullable CubeFace face) {
	/** {@link #id()} of every space frame; face frames use the face's ordinal. */
	public static final int SPACE_ID = 6;

	public boolean isSpace() {
		return face == null;
	}

	/** Small number identifying this frame among its body's frames, for sending over the network. */
	public int id() {
		return face == null ? SPACE_ID : face.ordinal();
	}

	/** The frame of {@code body} with the given {@link #id()}, or null if there is none. */
	public static @Nullable Frame byId(BodySpec body, int id) {
		if (id == SPACE_ID) {
			return new Frame(body, null);
		}

		return id >= 0 && id < SPACE_ID ? new Frame(body, CubeFace.values()[id]) : null;
	}

	/** Converts between this frame's world ("plot") coordinates and the body's own coordinates (for space, space's axes about the body's center). */
	public FaceTransform transform() {
		return face == null ? body.spaceTransform() : body.faceTransform(face);
	}

	/**
	 * A position in this frame's plot, as an offset from the body's center in space's axes (the axes
	 * every body's space shares) at time {@code t}. A face map turns with its body; space does not.
	 * Arguments may alias.
	 */
	public Vector3d plotToSpace(Vector3dc plot, double t, Vector3d out) {
		transform().plotToBody(plot, out);
		return face == null ? out : body.spin().toSpace(out, t, out);
	}

	/** The opposite of {@link #plotToSpace}. Arguments may alias. */
	public Vector3d spaceToPlot(Vector3dc offset, double t, Vector3d out) {
		if (face != null) {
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

	public String friendlyName() {
		return face == null ? "space" : face.friendlyName();
	}
}
