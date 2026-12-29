package dev.outercraft.round;

import org.joml.Matrix3dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.math.CubeFace;

/**
 * Down in the ground by an edge of a ball, the column of blocks someone is in is drawn upright. Under the height the ground has at an edge columns lean
 * toward it as they are drawn, for deeper down they come to it ({@link RoundShape}): one looked straight down at another block than the one one stood on,
 * and the wall at the end of a tunnel leaned back out of reach. So each layer of blocks is moved aside by as much as that column leans there, and what is
 * round it stands as upright as makes no difference.
 *
 * <p>It comes to nothing by the plane between two faces, where the columns of both end that run square to each other: there it would jump as one goes from
 * the one's to the other's. And it begins little by little on the way down, so that a ditch stays where it is for who walks along it.
 *
 * <p>The graphics card works out the same ({@code shaders/include/round.glsl}), which a test holds against this.
 *
 * @param next which way out the edge is that is nearest along the axis after the face's own, as it is drawn: how far for each block, as far as it is upright
 * @param after the same along the one after that
 * @param fromNext how far from the one edge they are, and {@code fromAfter} from the other
 * @param deep how deep under the height of the ground there, which is {@code width} from the body's middle
 * @param thinner how much smaller the ball gets with each block down
 */
public record Upright(Vector3dc next, Vector3dc after, double fromNext, double fromAfter, double deep, double width, double thinner) {
	/**
	 * From how deep on it is upright, and how far from the plane between two faces (blocks). Over less than the 6 it would all but jump a block before that
	 * plane: over 4 a tunnel's ceiling went by at 13 times the speed one walks at, over 6 at 2.4 times.
	 */
	private static final double FULL_DOWN = 1.5, FULL_FROM_NEXT = 6;
	/** Layers farther up or down than this are moved as far as those there. */
	private static final double LAYERS = 16;
	/** What is farther from who it is upright for than so many blocks is moved less, and from so many more on not at all: the rest of the planet stays where it is. */
	private static final double NEARBY = 24, OVER = 40;

	/**
	 * For someone at a place, whose spot that is; null if nothing leans there.
	 *
	 * @param laid turns ways on the ball to how they are drawn there, and {@code size} is how big blocks are on it
	 */
	static @Nullable Upright of(RoundShape shape, RoundShape.Spot spot, Vector3dc at, Matrix3dc laid, double size) {
		if (spot.deep <= 0) {
			return null;
		}

		double fromNext = spot.width - Math.abs(at.get((spot.up + 1) % 3)), fromAfter = spot.width - Math.abs(at.get((spot.up + 2) % 3));
		Upright upright = new Upright(laid.transform(shape.outward(spot, true)).mul(much(fromNext, spot.deep)), laid.transform(shape.outward(spot, false)).mul(much(fromAfter, spot.deep)),
				fromNext, fromAfter, spot.deep, spot.width, size * RoundShape.MIDDLE / shape.halfWidth());
		return upright.most() < 1e-3 ? null : upright;
	}

	/**
	 * The place that is straight over someone's feet as it is drawn, as high up as {@code at} is: in the map that is over them where their column is
	 * upright, but by the plane between two faces one nearer to it.
	 */
	static Vector3dc over(RoundShape shape, CubeFace face, Vector3dc feet, Vector3dc at) {
		int up = face.axis();
		double width = shape.findPast(face, feet.x(), feet.y(), feet.z(), new RoundShape.Spot()).width, deep = width - feet.get(up) * face.sign(), above = Math.max(width - at.get(up) * face.sign(), 0);
		Vector3d over = new Vector3d(at);

		for (int i = 1; i < 3; i++) {
			int axis = (up + i) % 3;
			double along = feet.get(axis), from = width - Math.abs(along), drawn = RoundShape.pastEdge(from, -deep, width);
			// Between the one that would be if nothing were upright, and the one if all were: where the feet are drawn right under it.
			double near = RoundShape.toEdge(drawn, -above, width), far = Math.max(from, near);

			for (int k = 0; k < 30 && far - near > 1e-6; k++) {
				double middle = (near + far) / 2, much = much(middle, above);

				if (RoundShape.pastEdge(middle, -above, width) * (1 - much) + RoundShape.pastEdge(Math.max(middle, deep), -deep, width) * much < drawn) {
					near = middle;
				} else {
					far = middle;
				}
			}

			over.setComponent(axis, Math.copySign(width - near, along));
		}

		return over;
	}

	private static double much(double from, double deep) {
		return RoundShape.smooth(deep / FULL_DOWN) * RoundShape.smooth((from - deep) / FULL_FROM_NEXT);
	}

	/** Moves what is drawn of a place so deep under the height of its face's edge, so far from who it is upright for. */
	void move(double there, double away, Vector3d drawn) {
		drawn.fma(aside(fromNext, there, away), next).fma(aside(fromAfter, there, away), after);
	}

	/** How far toward an edge, at most, it moves anything. */
	public double most() {
		double high = Math.max(deep - LAYERS, 0), low = deep + LAYERS;
		return Math.hypot(next.length() * most(fromNext, high, low), after.length() * most(fromAfter, high, low));
	}

	private double most(double from, double high, double low) {
		double at = leans(from, deep);
		return Math.max((leans(from, high) - at) * (1 + LAYERS * thinner), at - leans(from, low));
	}

	private double aside(double from, double there, double away) {
		double layer = Math.clamp(there, Math.max(deep - LAYERS, 0), deep + LAYERS);
		return (leans(from, layer) - leans(from, deep)) * (1 - (layer - deep) * thinner) * (1 - RoundShape.smooth((away - NEARBY) / OVER));
	}

	/** How far from the edge the column is drawn so deep: at the edge from where it comes to the plane between the faces on. */
	private double leans(double from, double layer) {
		return RoundShape.pastEdge(Math.max(from, layer), -layer, width);
	}
}
