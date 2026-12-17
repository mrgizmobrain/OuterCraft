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
	/** How far round it (blocks) it pulls at all (faded out over the last quarter). */
	public static final double ZONE = 2_000_000;
	/** Its horizon's radius (blocks); its shadow is drawn 2.6 times that. */
	public static final double HORIZON = 6000;
	/** Its singularity's reach (blocks): within the horizon one falls on in to it (see BlackHole.within), and dies there. */
	public static final double SINGULARITY = 0.05 * HORIZON;
	/**
	 * How hard it pulls: as real gravity does (asked for on 2026-12-16), {@code PULL / (r - HORIZON)²} blocks per tick² at
	 * {@code r} blocks off (the Paczynski-Wiita stand-in for general relativity, as the Nether's black hole pulls: no
	 * stable orbit within 3 horizon radii), at most {@link #MOST} (which holds only within some 14,000 blocks, inside its
	 * innermost stable orbit at 18,000). Made twenty times as strong on 2026-12-17 ("way more gravity than it currently
	 * does"): 0.1 blocks a tick² 200,000 blocks off (four times a rocket's push), as much as a rocket's 400,000 off.
	 */
	private static final double PULL = 4e9, MOST = 3;
	/** The least share of time that runs, at its horizon. */
	public static final double SLOWEST = 0.15;

	private GalacticCenter() {
	}

	/** How hard it pulls (blocks per tick²) this far off (blocks). */
	public static double pull(double distance) {
		if (distance >= ZONE) {
			return 0;
		}

		double beyond = Math.max(1e-9, distance - HORIZON), t = Math.min(1, (ZONE - distance) / (0.25 * ZONE));
		return Math.min(MOST, PULL / (beyond * beyond)) * t * t * (3 - 2 * t);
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
