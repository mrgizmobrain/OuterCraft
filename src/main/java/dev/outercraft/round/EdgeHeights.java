package dev.outercraft.round;

import dev.outercraft.math.CubeFace;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * How high the ground stands along each of a cube planet's twelve edges, smoothed: what a planet drawn as a ball is folded
 * together at (see {@link RoundShape}), so that hills run over an edge unbroken. By the ground as its seed has it, so everyone
 * sees the same, whatever is built or dug there. In a sea by its bed, but no deeper than {@link #IN_A_SEA}: the water is drawn no farther than the
 * edge, and what lies in the shallows is as it is, too.
 *
 * <p>An edge is named by the axis it runs along (0 to 2) and which way it lies along the next two, in the body's own coordinates;
 * its heights go from one end to the other along that axis, in blocks over the body's half-width.
 */
public final class EdgeHeights {
	/** The edges, and into how many parts each is divided: it has one height more than that. (As many in any world: hills are wider in bigger ones.) */
	public static final int EDGES = 12, STEPS = 16;

	/** The ground is measured so many times as finely as the heights are kept. */
	private static final int FINER = 8;
	/** And smoothed over this share of the way from one to the next (a normal distribution's spread). */
	private static final double SMOOTHED = 0.625;

	/** How deep down in a sea, in blocks: with more of it an island by an edge would stand far out over the other side, in what is there. */
	private static final int IN_A_SEA = 6;

	/** Level ground, or none to go by. */
	public static final EdgeHeights LEVEL = new EdgeHeights(new float[EDGES * (STEPS + 1)]);

	private final float[] heights;

	private EdgeHeights(float[] heights) {
		this.heights = heights;
	}

	/** Measures a body's ground. Takes up to some tenths of a second: not for the render thread. */
	public static EdgeHeights of(BodySpec body) {
		return body.hasSurface() ? smoothed(measured(PlanetTerrain.of(body), body.halfWidth(), STEPS * FINER)) : LEVEL;
	}

	/** Which edge runs along {@code axis} and lies this way along the next axis and the one after. */
	public static int edge(int axis, boolean next, boolean afterNext) {
		return axis * 4 + (next ? 1 : 0) + (afterNext ? 2 : 0);
	}

	/** One of the heights: {@code step} from 0, at its axis's negative end, to {@link #STEPS}. */
	public float height(int edge, int step) {
		return heights[edge * (STEPS + 1) + step];
	}

	/** The height along an edge, from -1 at its axis's negative end to 1. */
	public double along(int edge, double t) {
		double x = Math.clamp((t + 1) / 2, 0, 1) * STEPS;
		int i = Math.min((int) x, STEPS - 1), first = edge * (STEPS + 1) + i;
		return heights[first] + (heights[first + 1] - heights[first]) * (x - i);
	}

	/** The ground along each edge, {@code fine} steps to it. */
	private static float[][] measured(PlanetTerrain terrain, int r, int fine) {
		float[][] found = new float[EDGES][fine + 1];

		for (int axis = 0; axis < 3; axis++) {
			for (int way = 0; way < 4; way++) {
				int edge = edge(axis, (way & 1) != 0, (way & 2) != 0);
				double[] middle = new double[3];
				middle[(axis + 1) % 3] = (way & 1) != 0 ? 1 : -1;
				middle[(axis + 2) % 3] = (way & 2) != 0 ? 1 : -1;
				// Of the two faces it lies between, one: the ground is the same from both.
				CubeFace face = CubeFace.owner(axis == 0 ? 0 : middle[0] * 2, middle[1], axis == 0 ? middle[2] * 0.5 : axis == 1 ? middle[2] : middle[2] * 0.5);

				for (int k = 0; k <= fine; k++) {
					middle[axis] = -1 + 2.0 * k / fine;
					found[edge][k] = (float) ground(terrain, face, r, middle);
				}
			}
		}

		return found;
	}

	/** How high the ground stands at a place on an edge: the biggest cube that has ground just inside its edge there, against the body's own. */
	private static double ground(PlanetTerrain terrain, CubeFace face, int r, double[] way) {
		double lx = face.bodyToLocal().applyX(way[0], way[1], way[2]), lz = face.bodyToLocal().applyZ(way[0], way[1], way[2]);
		// (Into lava one does not see.)
		int lowest = Math.max(terrain.hasSeas() ? PlanetTerrain.SEA_LEVEL_OFFSET - (terrain.seasAreLava() ? 0 : IN_A_SEA) : Integer.MIN_VALUE, -terrain.maxDepth()), up = terrain.maxRise();

		// From the top down, by big steps and then by single ones.
		for (int step : new int[] {4, 1}) {
			while (up > lowest && !groundAt(terrain, face, r + up, up, lx, lz)) {
				up -= step;
			}

			up = step == 1 ? up : Math.min(up + step - 1, terrain.maxRise());
		}

		return Math.max(up, lowest);
	}

	private static boolean groundAt(PlanetTerrain terrain, CubeFace face, double w, int up, double lx, double lz) {
		int ground = terrain.groundOffset(face, (int) Math.floor(lx * (w - 0.5)), (int) Math.floor(lz * (w - 0.5)));
		return ground != PlanetTerrain.NO_GROUND && ground >= up;
	}

	/** Smoothed along each edge, with one height for each corner however many edges end at it. */
	static EdgeHeights smoothed(float[][] measured) {
		int fine = measured[0].length - 1;
		float[] heights = new float[EDGES * (STEPS + 1)];
		double finer = (double) fine / STEPS, over = finer * SMOOTHED;

		for (int edge = 0; edge < EDGES; edge++) {
			for (int i = 0; i <= STEPS; i++) {
				double sum = 0, weight = 0;

				for (int k = 0; k <= fine; k++) {
					double off = (k - i * finer) / over, share = Math.exp(-off * off / 2);
					sum += share * measured[edge][k];
					weight += share;
				}

				heights[edge * (STEPS + 1) + i] = (float) (sum / weight);
			}
		}

		for (int corner = 0; corner < 8; corner++) {
			float sum = 0;

			for (int axis = 0; axis < 3; axis++) {
				sum += heights[end(axis, corner)];
			}

			for (int axis = 0; axis < 3; axis++) {
				heights[end(axis, corner)] = sum / 3;
			}
		}

		return new EdgeHeights(heights);
	}

	/** Where the height at a corner (a bit for each axis it lies along the positive way of) is kept for the edge along {@code axis}. */
	private static int end(int axis, int corner) {
		int edge = edge(axis, (corner >> (axis + 1) % 3 & 1) != 0, (corner >> (axis + 2) % 3 & 1) != 0);
		return edge * (STEPS + 1) + ((corner >> axis & 1) != 0 ? STEPS : 0);
	}
}
