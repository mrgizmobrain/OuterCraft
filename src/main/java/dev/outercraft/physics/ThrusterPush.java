package dev.outercraft.physics;

/**
 * How hard a thruster pushes, by tier: the speed it adds each tick it fires, in blocks per tick. Kept
 * apart from the item so the rules the numbers are tuned for can be unit-tested. The game's normal
 * gravity, the home planet's, is 0.08.
 *
 * <ul>
 * <li><b>Tier I</b> is for getting about where there is next to no weight: in space and in space
 * stations. A second of burn gets you up to a little more than walking speed; against a planet's gravity it
 * does little more than stretch a jump.
 * <li><b>Tier II</b> lifts you off moons and small planets. It pushes a little less than the home planet
 * pulls: on its ground that means high leaps and slow, safe descents, but never a climb away from it; only
 * near the build limit, where gravity has started fading, does it carry you up into space.
 * <li><b>Tier III</b> pushes a quarter harder than the home planet pulls: it climbs off its ground into
 * space, slowly at first, with fuel to spare. The heaviest worlds hold it.
 * <li><b>Tier IV</b> pushes more than three times as hard as the home planet pulls, and more than twice
 * as hard as the heaviest planet does: it climbs straight off the ground of any world.
 * </ul>
 *
 * <p>(All a third stronger since 2026-12-25, so that tier III gets off home. Until then it was tier III that
 * pushed a little less than home pulls.)
 */
public final class ThrusterPush {
	/** The strongest tier. */
	public static final int MAX_TIER = 4;

	private static final double[] PER_TICK = {0, 0.0135, 0.0675, 0.1, 0.27};

	private ThrusterPush() {
	}

	/** Speed added per tick of burn at a tier (1 to {@link #MAX_TIER}), in blocks per tick. */
	public static double perTick(int tier) {
		return PER_TICK[Math.clamp(tier, 1, MAX_TIER)];
	}
}
