package dev.outercraft.client.compat.sodium;

import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;

import dev.outercraft.client.round.RoundBounds;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.math.CubeFace;

/**
 * What of a face's sections is in view while its planet is drawn as a ball (Phase 10), or casts shadows into it: by where they are drawn, not by
 * where they are (see {@link RoundBounds}). Sodium asks for single sections and, going through its trees of them, for cubes of 2, 4 and more each way.
 */
public final class RoundFrustum implements Frustum {
	private final RoundBounds.Test sight;
	private final RoundBounds bounds;
	/** Whether what is drawn is only partly on the ball. */
	private final boolean partly;
	private final CubeFace face;
	/** The camera in the face's map; and how its axes turn into those of the camera's own (null: they are its own). */
	private final double x, y, z;
	private final @Nullable Matrix4f rotation;

	private RoundFrustum(RoundView view, RoundBounds.Test sight, CubeFace face, Vector3d there, @Nullable Matrix4f rotation) {
		this.sight = sight;
		this.bounds = view.bounds();
		this.partly = view.picture().amount() < 1;
		this.face = face;
		this.x = there.x;
		this.y = there.y;
		this.z = there.z;
		this.rotation = rotation;
	}

	/**
	 * What is seen of a face's blocks.
	 *
	 * @param sight what is, by where it is on the ball
	 * @param there the camera in that face's map
	 * @param rotation turns that map's axes to the camera's own map's; null if it is that
	 */
	static Viewport viewport(RoundView view, RoundBounds.Test sight, CubeFace face, Vector3d there, @Nullable Matrix4f rotation) {
		return new Viewport(new RoundFrustum(view, sight, face, there, rotation), there);
	}

	/** How much of a cube of sections is in view: {@code 1 << size} of them each way, its middle here from the camera. */
	private int seen(float cx, float cy, float cz, int size) {
		double half = 8 << size;
		long ball = bounds.ball(face, size, (int) Math.round((cx + x - half) / 16), (int) Math.round((cy + y - half) / 16), (int) Math.round((cz + z - half) / 16));

		if (rotation != null && partly) {
			Vector3f turned = rotation.transformPosition(new Vector3f(cx, cy, cz));
			cx = turned.x;
			cy = turned.y;
			cz = turned.z;
		}

		return sight.seen(bounds.x(ball), bounds.y(ball), bounds.z(ball), RoundBounds.out(ball), cx, cy, cz, (float) (half * 1.75 + 2));
	}

	@Override
	public boolean testSection(float x, float y, float z) {
		return seen(x, y, z, 0) != RoundBounds.Test.NONE;
	}

	@Override
	public boolean testSectionExpanded(float x, float y, float z, float more) {
		return seen(x, y, z, 0) != RoundBounds.Test.NONE;
	}

	@Override
	public boolean testAab(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
		return intersectAab(minX, minY, minZ, maxX, maxY, maxZ) < 0;
	}

	@Override
	public int intersectAab(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
		// (Sodium has them a little bigger than they are.)
		int size = Integer.numberOfTrailingZeros(Integer.highestOneBit((int) (maxX - minX) >> 4));

		// (Of one wholly in view, Sodium asks no more for what is in it.)
		return switch (size >= RoundBounds.LEVELS ? RoundBounds.Test.SOME : seen((minX + maxX) / 2, (minY + maxY) / 2, (minZ + maxZ) / 2, size)) {
			case RoundBounds.Test.NONE -> FrustumIntersection.PLANE_NX;
			case RoundBounds.Test.ALL -> FrustumIntersection.INSIDE;
			default -> FrustumIntersection.INTERSECT;
		};
	}
}
