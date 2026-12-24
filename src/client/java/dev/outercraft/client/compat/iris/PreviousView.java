package dev.outercraft.client.compat.iris;

import java.util.function.Supplier;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;

/**
 * A pack's {@code gbufferPreviousModelView}: the view it was given the last time it asked, for the places of this frame's
 * world. The world's axes as a pack is given them turn where the camera goes from one map into another, and on the way
 * into space (see {@link PackAxes}); the last frame's view is turned along, so that what a pack takes from the last
 * picture (its motion blur, its smoothing of edges, light kept from frame to frame) is found where it was. Iris keeps one
 * for each of a pack's programs, as here.
 */
public final class PreviousView implements Supplier<Matrix4fc> {
	private final Supplier<Matrix4fc> now;
	/** The view last given, as it was given, and from steady axes; and the count of the axes' changes then. */
	private final Matrix4f given = new Matrix4f(), fromSteady = new Matrix4f();
	private int version = -1;

	/** @param now the view as the pack is given it this frame */
	public PreviousView(Supplier<Matrix4fc> now) {
		this.now = now;
	}

	@Override
	public Matrix4fc get() {
		int axes = PackAxes.version();
		Matrix4f steady = axes < 0 ? null : PackAxes.fromSteady();
		Matrix4f previous = axes < 0 || version < 0 || axes == version ? new Matrix4f(given) : new Matrix4f(fromSteady).mul(new Matrix4f(steady).transpose());
		given.set(now.get());

		if (steady != null) {
			fromSteady.set(given).mul(steady);
		}

		version = axes;
		return previous;
	}
}
