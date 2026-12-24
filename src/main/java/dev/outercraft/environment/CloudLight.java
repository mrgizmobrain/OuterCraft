package dev.outercraft.environment;

import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * How brightly the star lights a planet's clouds at any place, against those where the camera is, whose brightness the game (or a
 * shader pack) sets by the time of day there: one law for all of them, so that they look the same from either side of an edge, and
 * turn from day to night along the layer instead of face by face (until 2026-12-23 those past an edge stood there as one dark wall).
 *
 * <p>From the ground they are as bright as the game has them over a place where the star stands as high. The higher the camera, the
 * more they are lit as a planet is seen from space: the brighter the more squarely the star shines on them.
 *
 * <p>The shaders work out the same (see {@code cloud_shell.vsh}, and {@code PackSourcePatches} for packs).
 *
 * @param sun which way the star is, in the body's axes (zero for none)
 * @param reach how near a cube's edge, in blocks, up starts to turn toward the next face's
 * @param steady how bright they are with the star far below the horizon
 * @param dawn how much brighter once it is day by the game's clouds, whose dawn is from {@link #FROM} to {@link #TO}
 * @param facing how much brighter with the star straight overhead, by how squarely it shines on them
 */
public record CloudLight(Vector3dc sun, double reach, double steady, double dawn, double facing) {
	/** The game's clouds at midnight, against noon's; and how high the star stands (as a sine) as they start to brighten, and once they are at their brightest. */
	public static final double NIGHT = 0.12, FROM = -0.42, TO = 0.035;
	/** How much brighter than at the camera they get at most: sunlit ones past an edge shine softly over the night here, not glaring. */
	public static final double BRIGHTEST = 3;
	/** How near an edge up starts to turn, against the planet's half width. */
	private static final double TURNS_WITHIN = 0.5;

	/** All alike. */
	public static final CloudLight EVEN = new CloudLight(new Vector3d(), 1, 1, 0, 0);

	/** How bright the game has its clouds with the star this high (as a sine), 1 by day. */
	public static double byTheGame(double height) {
		return NIGHT + (1 - NIGHT) * dawn(height);
	}

	private static double dawn(double height) {
		return Math.clamp((height - FROM) / (TO - FROM), 0, 1);
	}

	/**
	 * @param halfWidth the planet's
	 * @param camera how bright the clouds are where the camera is, 1 by day ({@link #byTheGame})
	 * @param space how far on the way to space the camera is, 0 on the ground, 1 above the air
	 * @param nightSide how bright what the star doesn't shine on looks from space
	 */
	public static CloudLight against(double camera, Vector3dc sun, double halfWidth, double space, double nightSide) {
		return new CloudLight(sun, TURNS_WITHIN * halfWidth, ((1 - space) * NIGHT + space * nightSide) / camera, (1 - space) * (1 - NIGHT) / camera, space * (1 - nightSide) / camera);
	}

	/** As from space: {@code nightSide} where the star doesn't shine, and up to {@code day} more where it does. */
	public static CloudLight fromSpace(Vector3dc sun, double halfWidth, double nightSide, double day) {
		return new CloudLight(sun, TURNS_WITHIN * halfWidth, nightSide, 0, day);
	}

	/** Which way is up at a place, from the planet's middle: its face's way, or on the way to the next face's near an edge. */
	public Vector3d up(double x, double y, double z) {
		double most = Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z)));
		return new Vector3d(turned(x, most), turned(y, most), turned(z, most)).normalize();
	}

	private double turned(double along, double most) {
		double t = Math.clamp((Math.abs(along) - (most - reach)) / reach, 0, 1);
		return t * t * (3 - 2 * t) * Math.signum(along);
	}

	/** How bright clouds at a place, from the planet's middle, are against those at the camera. */
	public double at(double x, double y, double z) {
		double height = up(x, y, z).dot(sun);
		return Math.min(steady + dawn * dawn(height) + facing * Math.max(height, 0), BRIGHTEST);
	}
}
