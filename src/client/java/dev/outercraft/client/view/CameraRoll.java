package dev.outercraft.client.view;

import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/**
 * The short camera roll that plays when the player crosses a cube edge near the ground.
 *
 * <p>At the instant of a handoff the player is moved to the new face, where "up" points a quarter
 * turn away from where it did. Left alone, the view would snap. Instead the camera starts out
 * turned by exactly the amount that cancels the change (so nothing appears to move) and eases back
 * to upright, which the player sees as the world rolling into its new orientation. The eyes, which
 * sit above the feet along "up", ease from their old place to their new one in the same way.
 */
public final class CameraRoll {
	private static final long DURATION_NANOS = 450_000_000L;

	private static final Quaternionf offset = new Quaternionf();
	private static final Vector3f oldUp = new Vector3f(0, 1, 0);
	private static long startNanos;
	private static boolean active;

	private CameraRoll() {
	}

	/**
	 * @param initialOffset rotation which, applied on top of the new upright camera orientation, gives
	 *     back the orientation the camera had just before the handoff
	 * @param oldUpInNewFrame the direction that was "up" just before the handoff, in the new map's axes
	 */
	public static void start(Quaternionf initialOffset, Vector3fc oldUpInNewFrame) {
		// If a roll is already playing (two edges in quick succession), continue from where it is.
		Quaternionf current = new Quaternionf();

		if (current(current)) {
			initialOffset = new Quaternionf(initialOffset).mul(current);
		}

		offset.set(initialOffset);
		oldUp.set(oldUpInNewFrame);
		startNanos = System.nanoTime();
		active = true;
	}

	/** How far the roll has left to go, from 1 at the start to 0; negative when none is playing. */
	private static float remaining() {
		if (!active) {
			return -1;
		}

		float t = (System.nanoTime() - startNanos) / (float) DURATION_NANOS;

		if (t >= 1) {
			active = false;
			return -1;
		}

		return 1 - t * t * (3 - 2 * t);
	}

	/** Writes the rotation to apply right now into {@code out}; returns false when no roll is playing. */
	public static boolean current(Quaternionf out) {
		float remaining = remaining();

		if (remaining < 0) {
			return false;
		}

		out.identity().slerp(offset, remaining);
		return true;
	}

	/**
	 * Moves {@code direction} (which way the eyes are from the feet) part of the way back towards where
	 * "up" was before the handoff. Returns false, leaving it alone, when no roll is playing.
	 */
	public static boolean blendEyeDirection(Vector3f direction) {
		float remaining = remaining();

		if (remaining < 0) {
			return false;
		}

		direction.lerp(oldUp, remaining);

		if (direction.lengthSquared() > 1e-6f) {
			direction.normalize();
		}

		return true;
	}
}
