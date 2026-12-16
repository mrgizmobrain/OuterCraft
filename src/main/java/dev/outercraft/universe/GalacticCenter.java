package dev.outercraft.universe;

/**
 * The black hole at the galaxy's center, between the stars (Phase 7e). Since the whole galaxy is the whole world (Phase
 * 7c.4) it is at the world's middle, (0, 0, 0), some 15 million blocks from home at 1x, and as far as it looks: the
 * shrinking zone round it that once stood for the 380 million blocks to the galaxy's center is gone (chosen on
 * 2026-12-15, "Drop the shrinking").
 *
 * <p>Near it, it pulls ({@link #pull}), time runs slower ({@link #timeRate}), and past its horizon ({@link #HORIZON})
 * nothing comes back. No system's sphere comes within {@link dev.outercraft.galaxy.Galaxy#HOLE_CLEARING} of it.
 */
public final class GalacticCenter {
	/** How far round it (blocks) it pulls at all. */
	public static final double ZONE = 1_000_000;
	/** Its horizon's radius (blocks); its shadow is drawn 2.6 times that. */
	public static final double HORIZON = 6000;
	/**
	 * How hard it pulls: as real gravity does (asked for on 2026-12-16), {@code PULL / (r - HORIZON)²} blocks per tick² at
	 * {@code r} blocks off (the Paczynski-Wiita stand-in for general relativity, as the Nether's black hole pulls: no
	 * stable orbit within 3 horizon radii), at most {@link #MOST} (which holds only within some 14,000 blocks, inside its
	 * innermost stable orbit at 18,000).
	 */
	private static final double PULL = 2e8, MOST = 3;
	/** The least share of time that runs, at its horizon. */
	public static final double SLOWEST = 0.15;

	private GalacticCenter() {
	}

	/** How hard it pulls (blocks per tick²) this far off (blocks). */
	public static double pull(double distance) {
		double beyond = Math.max(1e-9, distance - HORIZON);
		return distance >= ZONE ? 0 : Math.min(MOST, PULL / (beyond * beyond));
	}

	/** How fast time runs this far off (blocks), as a share of far off: as near the Nether's black hole (see its timeRate). */
	public static double timeRate(double distance) {
		if (distance <= HORIZON) {
			return SLOWEST;
		}

		double r = 1 - HORIZON / distance;
		return Math.max(SLOWEST, r * r * r * r);
	}
}
