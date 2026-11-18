package dev.outercraft.universe;

import org.joml.Vector3d;

/**
 * A fixed (Kepler) orbit around a parent body. Bodies are never simulated: where a body is at any
 * moment is a pure function of the universe's time, so the server and every client agree on it
 * without sending anything.
 *
 * <p>The angles are measured against the system's own plane, which is worked out level (y up, an
 * orbit with no tilt running counter-clockwise seen from above) and then tilted as a whole onto the
 * {@link Ecliptic}, so that every face of every body gets a day and a night.
 *
 * @param parent index of the body this one orbits
 * @param semiMajorAxis half the long axis of the ellipse, in blocks
 * @param eccentricity 0 for a circle, below 1 for an ellipse
 * @param inclination tilt of the orbit from the horizontal plane, radians
 * @param ascendingNode direction (angle about y) in which the orbit rises through the horizontal plane, radians
 * @param periapsisArgument angle from the ascending node to the closest point, radians
 * @param meanAnomalyAtEpoch where along the orbit the body is at time 0, radians
 */
public record Orbit(int parent, double semiMajorAxis, double eccentricity, double inclination, double ascendingNode, double periapsisArgument,
		double meanAnomalyAtEpoch) {
	public Orbit {
		if (parent < 0 || !(semiMajorAxis > 0) || eccentricity < 0 || eccentricity >= 1) {
			throw new IllegalArgumentException("Not a closed orbit: parent " + parent + ", a " + semiMajorAxis + ", e " + eccentricity);
		}
	}

	public double periapsis() {
		return semiMajorAxis * (1 - eccentricity);
	}

	public double apoapsis() {
		return semiMajorAxis * (1 + eccentricity);
	}

	/** Ticks one lap takes around a parent with gravitational parameter {@code mu}. */
	public double period(double mu) {
		return 2 * Math.PI * Math.sqrt(semiMajorAxis * semiMajorAxis * semiMajorAxis / mu);
	}

	/**
	 * Position and velocity relative to the parent at time {@code t} (ticks), in blocks and blocks per
	 * tick. Either output may be null.
	 */
	public void stateAt(double mu, double t, Vector3d position, Vector3d velocity) {
		double a = semiMajorAxis, e = eccentricity;
		double n = Math.sqrt(mu / (a * a * a));
		double meanAnomaly = meanAnomalyAtEpoch + n * t;
		meanAnomaly -= 2 * Math.PI * Math.floor(meanAnomaly / (2 * Math.PI));
		double anomaly = eccentricAnomaly(meanAnomaly, e);
		double cos = Math.cos(anomaly), sin = Math.sin(anomaly);
		double root = Math.sqrt(1 - e * e);

		// In the orbit's own plane: p towards the closest point, q a quarter turn on in the direction of travel.
		double p = a * (cos - e), q = a * root * sin;
		double rate = n / (1 - e * cos);
		double vp = -a * sin * rate, vq = a * root * cos * rate;

		if (position != null) {
			toWorld(p, q, position);
		}

		if (velocity != null) {
			toWorld(vp, vq, velocity);
		}
	}

	/** Solves Kepler's equation {@code E - e sin E = M} for E. */
	static double eccentricAnomaly(double meanAnomaly, double e) {
		double anomaly = e < 0.8 ? meanAnomaly : Math.PI;

		for (int i = 0; i < 30; i++) {
			double step = (anomaly - e * Math.sin(anomaly) - meanAnomaly) / (1 - e * Math.cos(anomaly));
			anomaly -= step;

			if (Math.abs(step) < 1e-13) {
				break;
			}
		}

		return anomaly;
	}

	/**
	 * Turns a point in the orbit's plane into the game's axes. Worked out in the usual astronomical
	 * axes (z up), then x stays x, astronomical z becomes the game's y and astronomical y the game's -z;
	 * finally the level system is tilted onto the {@link Ecliptic}.
	 */
	private void toWorld(double p, double q, Vector3d out) {
		double cosO = Math.cos(ascendingNode), sinO = Math.sin(ascendingNode);
		double cosW = Math.cos(periapsisArgument), sinW = Math.sin(periapsisArgument);
		double cosI = Math.cos(inclination), sinI = Math.sin(inclination);

		double x = (cosO * cosW - sinO * sinW * cosI) * p + (-cosO * sinW - sinO * cosW * cosI) * q;
		double y = (sinO * cosW + cosO * sinW * cosI) * p + (-sinO * sinW + cosO * cosW * cosI) * q;
		double z = (sinW * sinI) * p + (cosW * sinI) * q;
		Ecliptic.tilt(out.set(x, z, -y));
	}
}
