package dev.outercraft.environment;

import java.util.List;

/**
 * Where a meteor may come down, as pure math: somewhere round a player, never right on one, and
 * (unless the game rule {@code outercraft:impacts_spare_bases} is off) well away from where players
 * live: beds and respawn points, campfires and lightning rods, and chunks players have spent a long
 * time in.
 */
public final class ImpactSites {
	/** A site is picked this many blocks from the player it comes down near, at most the second. */
	public static final double NEAREST = 48, FARTHEST = 160;
	/** Impacts keep this far from any player, always. */
	public static final double FROM_PLAYERS = 24;
	/** And, sparing bases, this far from beds, respawn anchors and respawn points. */
	public static final double FROM_HOMES = 48;
	/** And this far from campfires and lightning rods. */
	public static final double FROM_FIRES = 32;
	/** A chunk players have spent this many ticks in (an hour) is lived in, and spared. */
	public static final long LIVED_IN = 72_000;

	/** What an impact keeps away from. */
	public enum Kind {
		/** A player. */
		PLAYER,
		/** A bed, respawn anchor or respawn point. */
		HOME,
		/** A campfire or lightning rod. */
		FIRE;

		/** How far an impact keeps from one. */
		public double reach() {
			return switch (this) {
				case PLAYER -> FROM_PLAYERS;
				case HOME -> FROM_HOMES;
				case FIRE -> FROM_FIRES;
			};
		}
	}

	/** One thing an impact keeps away from, and where it is. */
	public record Obstacle(Kind kind, double x, double y, double z) {}

	private ImpactSites() {
	}

	/** The farthest any obstacle reaches: how far round a site to look for them. */
	public static double farthestReach() {
		return Math.max(FROM_PLAYERS, Math.max(FROM_HOMES, FROM_FIRES));
	}

	/**
	 * Whether a meteor may come down at a site.
	 *
	 * @param obstacles what is near it
	 * @param inhabited how long players have spent in the site's chunk, in ticks
	 * @param spareBases whether bases are spared (the game rule); players are spared always
	 */
	public static boolean allowed(double x, double y, double z, List<Obstacle> obstacles, long inhabited, boolean spareBases) {
		for (Obstacle o : obstacles) {
			if (o.kind() != Kind.PLAYER && !spareBases) {
				continue;
			}

			double dx = o.x() - x, dy = o.y() - y, dz = o.z() - z, reach = o.kind().reach();

			if (dx * dx + dy * dy + dz * dz < reach * reach) {
				return false;
			}
		}

		return !spareBases || inhabited < LIVED_IN;
	}

	/**
	 * A place to try round a player: an offset along the ground, evenly spread over the ring between
	 * {@link #NEAREST} and {@link #FARTHEST}, given two numbers in [0, 1).
	 */
	public static double[] candidate(double angleRoll, double distanceRoll) {
		double angle = angleRoll * 2 * Math.PI;
		double distance = Math.sqrt(NEAREST * NEAREST + distanceRoll * (FARTHEST * FARTHEST - NEAREST * NEAREST));
		return new double[] {distance * Math.cos(angle), distance * Math.sin(angle)};
	}
}
