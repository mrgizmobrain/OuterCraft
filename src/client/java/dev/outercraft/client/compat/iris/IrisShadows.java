package dev.outercraft.client.compat.iris;

import org.joml.FrustumIntersection;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.SimpleFrustum;
import net.irisshaders.iris.mixinterface.ShadowRenderListAccess;
import net.irisshaders.iris.shadows.ShadowRenderer;
import net.irisshaders.iris.shadows.ShadowRenderingState;
import net.irisshaders.iris.shadows.frustum.advanced.AdvancedShadowCullingFrustum;

import dev.outercraft.client.mixin.iris.ShadowFrustumAccessor;
import dev.outercraft.client.round.RoundBounds;
import dev.outercraft.client.round.RoundShadow;
import dev.outercraft.client.round.RoundView;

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

	/** Whether what can't shade anything in the picture need not be in the map: not if the pack takes the blocks round the camera from it too, for its colored light. */
	private static boolean shadesOnly() {
		return !allItSees && ShadowRenderer.FRUSTUM != null && ShadowRenderer.FRUSTUM.getClass() == AdvancedShadowCullingFrustum.class;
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
		return new Turned(turn, itSees(), caster());
	}

	/** What the shadow map sees, along the camera's map's axes. */
	private static Frustum itSees() {
		return new SimpleFrustum(new FrustumIntersection(new Matrix4f(ShadowRenderer.PROJECTION).mul(ShadowRenderer.MODELVIEW)));
	}

	/**
	 * What goes into the shadow map of a planet drawn as a ball, by where it is drawn: what the map sees that can shade something in the picture, as with one drawn as a
	 * cube, but by how far each thing goes all round (as a box round that it would be nearly twice as big).
	 *
	 * @param own whether it is the camera's own face, of which Iris takes all that it finds, seen by the map or not
	 */
	public static RoundShadow castingOnABall(RoundView round, boolean own) {
		Frustum caster = caster();
		FrustumIntersection map = new FrustumIntersection(new Matrix4f(ShadowRenderer.PROJECTION).mul(ShadowRenderer.MODELVIEW));

		if (!shadesOnly()) {
			return new RoundShadow(round, (x, y, z, out) -> {
				int seen = own ? RoundBounds.Test.ALL : in(map.intersectSphere(x, y, z, out));
				return seen == RoundBounds.Test.NONE || caster == null ? seen : Math.min(seen, in(caster.intersectAab(x - out, y - out, z - out, x + out, y + out, z + out)));
			});
		}

		ShadowFrustumAccessor frustum = (ShadowFrustumAccessor) ShadowRenderer.FRUSTUM;
		float[][] planes = new float[frustum.outercraft$planeCount()][];

		for (int i = 0; i < planes.length; i++) {
			float[] plane = frustum.outercraft$planes()[i];
			float length = Vector3f.length(plane[0], plane[1], plane[2]);
			planes[i] = new float[] {plane[0] / length, plane[1] / length, plane[2] / length, plane[3] / length};
		}

		return new RoundShadow(round, (x, y, z, out) -> {
			int casts = RoundBounds.Test.ALL;

			for (float[] plane : planes) {
				float inside = plane[0] * x + plane[1] * y + plane[2] * z + plane[3];

				if (inside < -out) {
					return RoundBounds.Test.NONE;
				}

				casts = inside < out ? RoundBounds.Test.SOME : casts;
			}

			return Math.min(casts, in(map.intersectSphere(x, y, z, out)));
		});
	}

	/** How much of something is in, by what a test of it against the sides of a view says. */
	private static int in(int intersection) {
		return intersection == FrustumIntersection.INSIDE ? RoundBounds.Test.ALL : intersection == FrustumIntersection.INTERSECT ? RoundBounds.Test.SOME : RoundBounds.Test.NONE;
	}

	/** How many blocks of the ball go by one place that the shadow map's squares are kept by (see {@link #snapped}). */
	private static final double ANCHORS = 32;

	/**
	 * How far the shadow map is moved, in the camera's map's axes, for its squares to stay where they are on a planet drawn as a ball while that turns under who walks
	 * on it (Iris does it by the camera's place in the map, for ground that stays put): else the edges of shadows crawl. Null where there is none.
	 *
	 * @param interval the pack's: the map moves on by steps this big
	 */
	public static @Nullable Vector3f snapped(float interval) {
		RoundView round = RoundView.now();

		if (round == null || !(interval > 0)) {
			return null;
		}

		// From a place on the ball near the player: how big the ball is drawn changes a little on the way, which far from there would move them after all.
		Vector3dc feet = round.picture().drawnFeet(), eye = round.eyeOnBall();
		double size = round.picture().size();
		Vector3d moved = new Vector3d(step(eye.x(), feet.x(), size, interval), step(eye.y(), feet.y(), size, interval), step(eye.z(), feet.z(), size, interval));
		return new Vector3f(round.mapToBall().transpose().transform(moved));
	}

	private static double step(double eye, double feet, double size, float interval) {
		double from = (eye - Math.rint(feet / ANCHORS) * ANCHORS) / size;
		return from - Math.floor(from / interval) * interval - interval / 2;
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
