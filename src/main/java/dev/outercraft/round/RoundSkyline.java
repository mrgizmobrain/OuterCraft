package dev.outercraft.round;

import java.util.Arrays;

import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * What a planet's ground hides of itself from one place, when it is drawn as a ball: for each way round that place, how high the
 * highest line of sight is that ends in the ground before it has come so far. What lies farther off and under it is not seen: all that is
 * past the horizon, and what is behind a hill.
 *
 * <p>A line of sight ends in ground that is solid all the way down ({@link Part#to}), as the far ground is. In real blocks there may be a way
 * in, a cave or a tunnel, and maybe one out again: there a line ends only once it has been under the ground ({@link Part#ground}) for {@link #THROUGH}
 * blocks, which is farther than can be seen through one. Where nothing is known of a part of the ground, nothing is hidden by it.
 */
public final class RoundSkyline {
	/** So many ways round are told apart, and so many steps of how far off, from under the eye to the ball's other side. */
	private static final int WAYS = 64, STEPS = 64;
	/** No line of sight is as long as this under the ground, in blocks. */
	public static final double THROUGH = 64;

	/** The angle from under the eye at which each step begins, seen from the ball's middle, its cosine and its sine. (Even steps of the sine of half of it: about even ones near by.) */
	private static final double[] ANGLE = new double[STEPS + 1], COS = new double[STEPS + 1], SIN = new double[STEPS + 1];

	static {
		for (int k = 0; k <= STEPS; k++) {
			double half = k / (double) STEPS;
			ANGLE[k] = 2 * Math.asin(half);
			COS[k] = 1 - 2 * half * half;
			SIN[k] = 2 * half * Math.sqrt(1 - half * half);
		}
	}

	/**
	 * A part of the ground, or of what is on it, as it is drawn on the ball: within so much of a turn of one way from the ball's middle.
	 *
	 * @param x which way from the ball's middle its own middle is, with y and z (of length 1)
	 * @param half how far from there it goes, as an angle at the ball's middle
	 * @param to how far from the ball's middle it is solid, all of it and all the way from there (0: not known)
	 * @param ground how far from there its ground is, but for a few holes in it, and caves under it (0: not known)
	 * @param high how far from there the highest of it is
	 */
	public record Part(float x, float y, float z, float half, float to, float ground, float high) {
	}

	private final Vector3d eye = new Vector3d(), up = new Vector3d(), east = new Vector3d(), north = new Vector3d();
	/** How far the eye is from the ball's middle, and how far it may move; and how far round the ball from there anything can be seen, as the cosine of an angle, and in steps. */
	private double far, room, least;
	private int steps;
	/** By way and step: how far from the ball's middle all parts there are solid, and how far their ground is; and the line of sight up to the end of that step, as how much it rises on its way. */
	private final float[] to = new float[WAYS * STEPS], ground = new float[WAYS * STEPS];
	private final double[] line = new double[WAYS * STEPS];
	/** By step, how much a line of sight rises at most that is under the ground all through it; and how far round the ball {@link #THROUGH} is. */
	private final double[] under = new double[STEPS];
	private double through;
	/** Which ways and steps the part last looked at spans. */
	private double nearest, farthest;
	private int firstStep, lastStep, firstWay, lastWay;

	/**
	 * Begins it anew, for an eye at a place on the ball, in its own coordinates and size.
	 *
	 * @param room it is to stay right while the eye moves by up to this, in blocks
	 * @param ball how far its ground is from its middle, more or less
	 * @param core how far from there all is ground, everywhere (0: not known), and {@code most} how far the highest of it all is: with that, it is known how
	 *     far round anything can be seen at best
	 */
	public void begin(Vector3dc eye, double room, double ball, double core, double most) {
		this.eye.set(eye);
		this.room = room;
		far = eye.length();
		through = THROUGH / ball;
		double round = core > 0 && core < far ? Math.acos(core / (far + room)) + Math.acos(Math.min(core / most, 1)) + (1 + room) / far : Math.PI;
		least = round < Math.PI ? Math.cos(round) : -2;
		steps = round < Math.PI ? Math.min((int) (Math.sin(round / 2) * STEPS) + 1, STEPS) : STEPS;
		up.set(eye).div(far);
		up.cross(Math.abs(up.y) < 0.9 ? new Vector3d(0, 1, 0) : new Vector3d(1, 0, 0), east).normalize();
		up.cross(east, north);
		Arrays.fill(to, Float.MAX_VALUE);
		Arrays.fill(ground, Float.MAX_VALUE);
	}

	/** Where the eye was, and how far it may have moved since. */
	public Vector3dc eye() {
		return eye;
	}

	public double room() {
		return room;
	}

	/** Whether a part is so near that some of it might be seen: else it need not be added. */
	public boolean isNear(Part part) {
		// (A cosine changes by no more than the angle does.)
		return part.x * up.x + part.y * up.y + part.z * up.z + part.half >= least;
	}

	/**
	 * Adds a part of the ground. What none has been added of counts as not known.
	 *
	 * @param solid whether it is as solid as it says: there are no caves in it
	 */
	public void add(Part part, boolean solid) {
		if (!isNear(part)) {
			return;
		}

		span(part.x, part.y, part.z, part.half + room / far);
		float all = solid ? part.to - (float) room : 0, over = part.ground - (float) room;

		for (int way = firstWay; way <= lastWay; way++) {
			int row = (way & WAYS - 1) * STEPS;

			for (int step = firstStep; step <= lastStep; step++) {
				to[row + step] = Math.min(to[row + step], all);
				ground[row + step] = Math.min(ground[row + step], over);
			}
		}
	}

	/** Works the lines of sight out, once every part has been added. */
	public void finish() {
		for (int way = 0; way < WAYS; way++) {
			double highest = Double.NEGATIVE_INFINITY;
			int row = way * STEPS;
			// (From under it there may be a way out.)
			boolean over = ground[row] < far;

			for (int step = 0; step < steps; step++) {
				double solid = known(to[row + step]), top = known(ground[row + step]);
				under[step] = top > 0 ? Math.min(rise(top, step), rise(top, step + 1)) : Double.NEGATIVE_INFINITY;

				if (solid > 0 && (step > 0 || solid < far)) {
					highest = Math.max(highest, Math.max(rise(solid, step), rise(solid, step + 1)));
				}

				if (over) {
					double all = Double.POSITIVE_INFINITY;

					for (int back = step; back >= 0 && all > highest; back--) {
						all = Math.min(all, under[back]);

						if (ANGLE[step + 1] - ANGLE[back] >= through) {
							highest = Math.max(highest, all);
							break;
						}
					}
				}

				line[row + step] = highest;
			}

			Arrays.fill(line, row + steps, row + STEPS, highest);
		}
	}

	private static float known(float distance) {
		return distance == Float.MAX_VALUE ? 0 : distance;
	}

	/**
	 * How much the line from the eye to what is so far from the ball's middle, where a step begins, rises on its way. (Straight down every line is
	 * over it; and going straight through the ball every one ends.)
	 */
	private double rise(double distance, int step) {
		return step == 0 || step == STEPS ? Double.NEGATIVE_INFINITY : (distance * COS[step] - far) / (distance * SIN[step]);
	}

	/** Whether none of a part can be seen. */
	public boolean hides(Part part) {
		span(part.x, part.y, part.z, part.half + room / far);

		if (firstStep == 0) {
			return false;
		}

		double top = highest(part.high + room);

		for (int way = firstWay; way <= lastWay; way++) {
			if (!(top <= line[(way & WAYS - 1) * STEPS + firstStep - 1])) {
				return false;
			}
		}

		return true;
	}

	/** How much the highest line from the eye rises to what is so far from the ball's middle, over the span last worked out. */
	private double highest(double distance) {
		double near = 1 - 2 * nearest * nearest, touches = distance / far, across = 2 * nearest * Math.sqrt(1 - nearest * nearest);

		if (touches < 1 && near > touches) {
			double end = 1 - 2 * farthest * farthest;

			// The line that touches a ball of that size; or all of it is nearer than where that does.
			return end < touches ? -Math.sqrt(far * far - distance * distance) / distance
					: (distance * end - far) / (distance * 2 * farthest * Math.sqrt(1 - farthest * farthest));
		}

		return (distance * near - far) / (distance * across);
	}

	/** Works out which ways and steps are touched by what is within an angle of a way from the ball's middle. */
	private void span(double x, double y, double z, double half) {
		double along = x * up.x + y * up.y + z * up.z, e = x * east.x + y * east.y + z * east.z, n = x * north.x + y * north.y + z * north.z;
		// (The sine of half an angle changes by half as much as that at most.)
		double middle = Math.sqrt(Math.max((1 - along) / 2, 0)), wide = half / Math.max(Math.sqrt(e * e + n * n), 1e-9);
		nearest = Math.max(middle - half / 2, 0);
		farthest = Math.min(middle + half / 2, 1);
		firstStep = Math.min((int) (nearest * STEPS), STEPS - 1);
		lastStep = Math.min((int) (farthest * STEPS), STEPS - 1);

		if (wide >= 1) {
			firstWay = 0;
			lastWay = WAYS - 1;
			return;
		}

		// How far round it goes either way: no less than the arc sine. By four times how far round a square, not a circle, which is no more.
		double round = wide * (1 + 0.5708 * wide * wide), part = n / (Math.abs(e) + Math.abs(n)), way = e < 0 ? 2 - part : part;
		firstWay = (int) Math.floor((way - round) * (WAYS / 4.0));
		lastWay = Math.min((int) Math.floor((way + round) * (WAYS / 4.0)), firstWay + WAYS - 1);
	}
}
