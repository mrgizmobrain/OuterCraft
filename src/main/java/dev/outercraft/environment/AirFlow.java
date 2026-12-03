package dev.outercraft.environment;

import org.joml.Vector3d;

/**
 * The air rushing out of a room through a break, as one smooth flow (asked for on 2026-12-02, in place of
 * a pull that switched to a throw at the break): toward the break inside the room, faster and harder the
 * nearer, through it, and on out in a jet that spreads and slows. Whatever is in it is carried along: each
 * tick its speed is brought a share of the way to the air's, the share also the greater the nearer the
 * break. So nothing changes all at once anywhere, and nothing goes faster than the air.
 *
 * <p>Inside, the air heads for a point a little way out past the break, so near it, it also brings what it
 * carries onto the line straight out through the break, to go through it rather than against its sides.
 * Outside, it heads away from a point as far behind the break, in a cone. Pure math, in any axes.
 */
public final class AirFlow {
	/** How fast the air goes at the break with the room's air all there, and far from it in the room, blocks per tick. */
	static final double AT_BREAK = 1.8, ACROSS_ROOM = 0.3;
	/** The share of the difference between a thing's speed and the air's made up each tick, at the break and far across the room. */
	static final double HOLD_AT_BREAK = 0.55, HOLD_ACROSS_ROOM = 0.08;
	/** Inside, how far from the break the air is half as fast (and its hold half as strong) as at it, blocks; outside, the jet's. */
	static final double NEAR = 2.5, JET = 3;
	/** The air heads this far out past the break inside, and away from as far behind it outside. */
	static final double LEAD = 1.5;
	/** Outside, the jet ends between these distances from the break. */
	static final double JET_FADES = 8, JET_ENDS = 12;

	private AirFlow() {
	}

	/**
	 * The air's velocity at a point, and how strongly it holds what is there.
	 *
	 * @param d the point less the middle of the break
	 * @param out the way out through the break (a unit vector)
	 * @param pressure how much of the room's air is left to push, 0 to 1
	 * @param flow set to the air's velocity, blocks per tick
	 * @return the share of the difference made up each tick (0 where the air does not reach)
	 */
	public static double at(Vector3d d, Vector3d out, double pressure, Vector3d flow) {
		double along = d.dot(out), far = d.length();
		double asideX = d.x - out.x * along, asideY = d.y - out.y * along, asideZ = d.z - out.z * along;
		double aside = Math.sqrt(asideX * asideX + asideY * asideY + asideZ * asideZ);
		double speed, hold;

		if (along < 0) {
			// In the room: toward a point past the break.
			double near = 1 / (1 + far * far / (NEAR * NEAR));
			speed = ACROSS_ROOM + (AT_BREAK - ACROSS_ROOM) * near;
			hold = HOLD_ACROSS_ROOM + (HOLD_AT_BREAK - HOLD_ACROSS_ROOM) * near;
			flow.set(out).mul(LEAD).sub(d);
		} else {
			// Out of it: a jet spreading from a point behind the break, ending in a cone and with distance.
			double near = 1 / (1 + far * far / (JET * JET));
			double cone = 1 - smoothstep(-0.5, 0.5, aside - (1 + 0.5 * along)), end = 1 - smoothstep(JET_FADES, JET_ENDS, far);
			speed = AT_BREAK * near * cone * end;
			hold = HOLD_AT_BREAK * near * cone * end;
			flow.set(out).mul(LEAD).add(d);
		}

		double p = Math.clamp(pressure, 0, 1);
		double length = flow.length();

		if (length < 1e-9 || hold <= 0) {
			flow.zero();
			return 0;
		}

		flow.mul(speed * (0.4 + 0.6 * p) / length);
		return hold * p;
	}

	/** A speed after a tick in the air: brought {@code hold} of the way to the air's. */
	public static Vector3d carry(Vector3d velocity, Vector3d flow, double hold) {
		return velocity.add((flow.x - velocity.x) * hold, (flow.y - velocity.y) * hold, (flow.z - velocity.z) * hold);
	}

	private static double smoothstep(double from, double to, double x) {
		double t = Math.clamp((x - from) / (to - from), 0, 1);
		return t * t * (3 - 2 * t);
	}
}
