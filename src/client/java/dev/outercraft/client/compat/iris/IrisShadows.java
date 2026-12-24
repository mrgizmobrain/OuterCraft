package dev.outercraft.client.compat.iris;

import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.SimpleFrustum;
import net.irisshaders.iris.mixinterface.ShadowRenderListAccess;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.irisshaders.iris.shadows.ShadowRenderingState;

/**
 * Iris's shadow pass, for the neighboring faces drawn folded with Sodium. Iris culls and draws the
 * terrain a second time from the star, and keeps a second set of Sodium's lists for it, swapped in
 * for the pass on Sodium's own terrain manager only; the other faces' managers are swapped here in
 * step with it (see {@code FoldedSodium#matchShadowPass}). Loaded only with Iris.
 */
public final class IrisShadows {
	private IrisShadows() {
	}

	/** Whether Iris is drawing its shadow map now. */
	public static boolean active() {
		return ShadowRenderingState.areShadowsCurrentlyBeingRendered();
	}

	/** For tests: everything the shadow map sees goes into it, whether or not it can shade anything in the picture (see {@link #casts}). */
	public static boolean allItSees;

	/**
	 * Whether a box (from the camera, along its map's axes) can shade anything in the picture: Iris's own test for the terrain the game draws,
	 * what the camera sees, drawn out toward the star (or as much as a pack asks for that takes more than shadows from the map).
	 */
	public static boolean casts(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
		return !(caster() instanceof Frustum caster) || caster.testAab(minX, minY, minZ, maxX, maxY, maxZ);
	}

	private static @Nullable Frustum caster() {
		return !allItSees && ShadowRenderer.FRUSTUM instanceof Frustum caster ? caster : null;
	}

	/**
	 * Which of a neighboring face's sections go into the shadow map: of those it sees (its projection times its view, from the star, as
	 * OuterCraft turns it), the ones that can shade something in the picture, as with the camera's own face (see {@link #casts}). Until
	 * 2026-12-24 it was all of those it sees: by an edge, a quarter of a frame's work.
	 *
	 * @param turn from the face's axes to the camera's map's, by quarter turns
	 */
	public static Frustum casting(Matrix4fc turn) {
		return new Turned(turn, new SimpleFrustum(new FrustumIntersection(new Matrix4f(ShadowRenderer.PROJECTION).mul(ShadowRenderer.MODELVIEW))), caster());
	}

	/** Two tests of boxes along the camera's map's axes (the second may be none), for boxes along the axes of a face turned to them. */
	private record Turned(Matrix4fc turn, Frustum seen, @Nullable Frustum caster) implements Frustum {
		private float x(float x, float y, float z) {
			return turn.m00() * x + turn.m10() * y + turn.m20() * z;
		}

		private float y(float x, float y, float z) {
			return turn.m01() * x + turn.m11() * y + turn.m21() * z;
		}

		private float z(float x, float y, float z) {
			return turn.m02() * x + turn.m12() * y + turn.m22() * z;
		}

		@Override
		public boolean testAab(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
			// (Turned by quarters, a corner and the one across from it are still that, the lesser and the greater maybe the other way round.)
			float ax = x(minX, minY, minZ), ay = y(minX, minY, minZ), az = z(minX, minY, minZ), bx = x(maxX, maxY, maxZ), by = y(maxX, maxY, maxZ), bz = z(maxX, maxY, maxZ);
			float x0 = Math.min(ax, bx), y0 = Math.min(ay, by), z0 = Math.min(az, bz), x1 = Math.max(ax, bx), y1 = Math.max(ay, by), z1 = Math.max(az, bz);
			return seen.testAab(x0, y0, z0, x1, y1, z1) && (caster == null || caster.testAab(x0, y0, z0, x1, y1, z1));
		}

		@Override
		public int intersectAab(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
			float ax = x(minX, minY, minZ), ay = y(minX, minY, minZ), az = z(minX, minY, minZ), bx = x(maxX, maxY, maxZ), by = y(maxX, maxY, maxZ), bz = z(maxX, maxY, maxZ);
			float x0 = Math.min(ax, bx), y0 = Math.min(ay, by), z0 = Math.min(az, bz), x1 = Math.max(ax, bx), y1 = Math.max(ay, by), z1 = Math.max(az, bz);
			int first = seen.intersectAab(x0, y0, z0, x1, y1, z1);

			if (caster == null || first != FrustumIntersection.INSIDE && first != FrustumIntersection.INTERSECT) {
				return first;
			}

			int second = caster.intersectAab(x0, y0, z0, x1, y1, z1);
			return second == FrustumIntersection.INSIDE ? first : second;
		}

		@Override
		public boolean testSection(float x, float y, float z) {
			float x0 = x(x, y, z), y0 = y(x, y, z), z0 = z(x, y, z);
			return seen.testSection(x0, y0, z0) && (caster == null || caster.testSection(x0, y0, z0));
		}

		@Override
		public boolean testSectionExpanded(float x, float y, float z, float extend) {
			float x0 = x(x, y, z), y0 = y(x, y, z), z0 = z(x, y, z);
			return seen.testSectionExpanded(x0, y0, z0, extend) && (caster == null || caster.testSectionExpanded(x0, y0, z0, extend));
		}
	}

	/** Swaps a manager's lists (and its uniforms') to the shadow pass's set, or back. */
	public static void scope(Object manager, Object uniforms, boolean shadow) {
		if (shadow) {
			((ShadowRenderListAccess) manager).iris$beginShadowRenderListScope();
			((ShadowRenderListAccess) uniforms).iris$beginShadowRenderListScope();
		} else {
			((ShadowRenderListAccess) manager).iris$endShadowRenderListScope();
			((ShadowRenderListAccess) uniforms).iris$endShadowRenderListScope();
		}
	}
}
