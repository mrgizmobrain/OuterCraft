package dev.outercraft.environment;

/**
 * How often meteors come down on a body, as pure math. A stronger pull draws more in; air burns most
 * of them up on the way, as shooting stars.
 *
 * <p>Air is given as a density ({@link dev.outercraft.universe.PlanetType.Air#density}), 0 for none and
 * 1 for air like Cradle's, thin air 0.37, thick toxic air and giants' gas far more;
 * the share of meteors that get through it falls off exponentially, all of them through
 * none, about a third through thin air (0.37) and one in twenty through Cradle's.
 */
public final class ImpactRate {
	/** Impacts an hour near (within about 150 blocks of) one player, on an airless body of the game's own gravity. */
	static final double IMPACTS_PER_HOUR = 3;
	/** Meteors an hour burning up overhead, seen from one place on a planet with air like Cradle's and its gravity. */
	static final double SHOOTING_STARS_PER_HOUR = 20;
	/** How strongly air stops meteors: the share that gets through is e to the minus this times its density. */
	static final double BURN_UP = 3;
	/** Ticks in an hour. */
	static final double TICKS_PER_HOUR = 72_000;

	private ImpactRate() {
	}

	/** The share of meteors that get through air of this density (0 none, 1 Cradle's). */
	public static double throughAir(double air) {
		return Math.exp(-BURN_UP * Math.max(0, air));
	}

	/** Impacts an hour near one player on a body of this gravity (a multiple of the game's) and air. */
	public static double impactsPerHour(double gravity, double air) {
		return IMPACTS_PER_HOUR * Math.max(0, gravity) * throughAir(air);
	}

	/** Shooting stars an hour seen from one place on a body of this gravity and air (none without air). */
	public static double shootingStarsPerHour(double gravity, double air) {
		return SHOOTING_STARS_PER_HOUR * Math.max(0, gravity) * (1 - throughAir(air));
	}

	/** The chance of one in any one tick, for this many an hour. */
	public static double perTick(double perHour) {
		return perHour / TICKS_PER_HOUR;
	}
}
