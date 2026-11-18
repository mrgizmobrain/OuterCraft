package dev.outercraft.universe;

import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;

/**
 * One coordinate frame of a body: either one of its six face maps (where the blocks are), or the
 * block-free space around it (where things fall and orbit).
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

	/** Converts between this frame's world ("plot") coordinates and the body's own coordinates. */
	public FaceTransform transform() {
		return face == null ? body.spaceTransform() : body.faceTransform(face);
	}

	public String friendlyName() {
		return face == null ? "space" : face.friendlyName();
	}
}
