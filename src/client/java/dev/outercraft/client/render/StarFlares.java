package dev.outercraft.client.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Solar flares (Phase 7d): loops of fire rising off the edge of a star as it is seen, and off the Nether's
 * gateways. Each star has a few at a time, each rising from somewhere on its edge, arching up and falling
 * back over some seconds, then rising again elsewhere; all worked out from the star's seed and the time,
 * so every player sees the same ones.
 */
public final class StarFlares {
	/** Flares at a time round one star. */
	public static final int COUNT = 7;
	/** Soft glows along a star's flare. */
	private static final int GLOWS = 28;
	/** Below this size in the view (radians across a star's edge), its flares are not drawn. */
	private static final double SMALLEST = 0.012;

	/**
	 * One flare at one moment: where on the edge it rises (an angle round it, in radians), how far round the edge
	 * its foot reaches each way, how high it stands (in the edge's radii), and how bright it is (0 to 1).
	 */
	public record Loop(double angle, double span, double height, float strength) {
	}

	private StarFlares() {
	}

	/** The flares of a star (by its seed) at a time, in ticks. */
	public static Loop[] at(long seed, double ticks) {
		Loop[] loops = new Loop[COUNT];

		for (int i = 0; i < COUNT; i++) {
			long h = mix(seed + i * 0x9E3779B97F4A7C15L);
			double period = 180 + (h >>> 40) % 260, offset = (h >>> 8 & 0xFFFF) / 65536.0;
			double u = ticks / period + offset;
			long cycle = (long) Math.floor(u);
			double phase = u - cycle;
			long c = mix(h ^ cycle * 0xC2B2AE3D27D4EB4FL);
			double rise = Math.sin(Math.PI * phase);
			// Arches, their feet well apart, as high as they are wide or less.
			loops[i] = new Loop(2 * Math.PI * unit(c), 0.12 + 0.2 * unit(c >>> 21), (0.14 + 0.36 * unit(c >>> 42)) * Math.pow(rise, 0.6), (float) rise);
		}

		return loops;
	}

	/** A point along a flare, {@code s} from 0 (one foot) to 1 (the other): its angle round the edge, and how far out, in the edge's radii. */
	public static double angleAlong(Loop loop, double s) {
		return loop.angle + loop.span * (2 * s - 1);
	}

	public static double outAlong(Loop loop, double s) {
		return 1 + loop.height * Math.sin(Math.PI * s);
	}

	/**
	 * Draws a star's flares round its edge as seen from the camera, as runs of soft glows (see {@link DistantBodies#glow}).
	 *
	 * @param center the star's middle, from the camera, in the camera's map axes
	 * @param edge how far from its middle its flares rise, in blocks
	 */
	static void draw(RenderTarget target, Vector3d center, double edge, long seed, double ticks, float strength, Vector3f color) {
		double distance = center.length();

		if (strength < 0.01f || distance < 1e-6 || edge / distance < SMALLEST) {
			return;
		}

		// All of them behind the camera (some two hundred glows, each with its place to work out and send).
		if (RenderSystem.getModelViewMatrixCopy().transformDirection(new Vector3f((float) center.x, (float) center.y, (float) center.z)).z > 2 * edge) {
			return;
		}

		// Two directions across the view, at the star.
		Vector3d toward = new Vector3d(center).div(distance);
		Vector3d across = new Vector3d(toward).cross(Math.abs(toward.y) < 0.9 ? new Vector3d(0, 1, 0) : new Vector3d(1, 0, 0)).normalize();
		Vector3d up = new Vector3d(across).cross(toward).normalize();
		Vector3d at = new Vector3d();
		DistantBodies.beginGlows(target);

		for (Loop loop : at(seed, ticks)) {
			for (int k = 0; k <= GLOWS; k++) {
				double s = k / (double) GLOWS;
				double angle = angleAlong(loop, s), out = outAlong(loop, s) * edge;
				at.set(center).fma(Math.cos(angle) * out, across).fma(Math.sin(angle) * out, up);
				// Brightest at its feet, where it leaves the star.
				float bright = (float) (strength * loop.strength() * (0.55 + 0.45 * Math.abs(2 * s - 1)));
				DistantBodies.glow(target, at, edge * 0.075, bright * 0.7f, 2.2f, new Vector3f(color));
			}
		}

		DistantBodies.endGlows();
	}

	private static long mix(long z) {
		z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
		z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
		return z ^ (z >>> 31);
	}

	private static double unit(long bits) {
		return (bits & 0x1FFFFF) / (double) 0x200000;
	}
}
