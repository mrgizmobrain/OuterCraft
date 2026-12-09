package dev.outercraft.client.compat.iris;

import net.irisshaders.iris.mixinterface.ShadowRenderListAccess;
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

	/**
	 * What the shadow map sees: its projection times its view (from the star, as OuterCraft turns it).
	 * The matrix Iris hands Sodium for the pass is its frustum's own, which is not this one.
	 */
	public static org.joml.Matrix4f cullMatrix() {
		return new org.joml.Matrix4f(net.irisshaders.iris.shadows.ShadowRenderer.PROJECTION).mul(net.irisshaders.iris.shadows.ShadowRenderer.MODELVIEW);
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
