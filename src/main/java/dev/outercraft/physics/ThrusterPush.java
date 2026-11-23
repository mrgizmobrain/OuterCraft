package dev.outercraft.physics;

/**
 * How hard a thruster pushes, by tier: the speed it adds each tick it fires, in blocks per tick. Kept
 * apart from the item so the rules the numbers are tuned for can be unit-tested. The game's normal
 * gravity, the home planet's, is 0.08.
 *
 * <ul>
 * <li><b>Tier I</b> is for getting about where there is next to no weight: in space, and later in space
 * stations. A second of burn gets you up to about walking speed; against a planet's gravity it does
 * little more than stretch a jump.
 * <li><b>Tier II</b> lifts you off moons and small planets, and climbs into space from the build limit,
 * slowly at first.
 * <li><b>Tier III</b> pushes a little less than the home planet's gravity pulls. On its ground that
 * means leaps of about a dozen blocks and slow, safe descents, but never a climb away from it; only near
 * the build limit, where gravity has started fading, does it carry you up into space. Smaller planets
 * and moons pull less, and can be left from the ground.
 * <li><b>Tier IV</b> pushes two and a half times as hard as the home planet pulls, and more than half
 * as hard again as the heaviest planet does: it climbs straight off the ground of any world.
 * </ul>
 */
public final class ThrusterPush {
	/** The strongest tier. */
	public static final int MAX_TIER = 4;

	private static final double[] PER_TICK = {0, 0.01, 0.05, 0.075, 0.2};

	private ThrusterPush() {
	}

	/** Speed added per tick of burn at a tier (1 to {@link #MAX_TIER}), in blocks per tick. */
	public static double perTick(int tier) {
		return PER_TICK[Math.clamp(tier, 1, MAX_TIER)];
	}
}
