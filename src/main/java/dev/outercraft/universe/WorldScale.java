package dev.outercraft.universe;

import java.util.List;

/**
 * A world's size, chosen with a slider when the world is made: every size and distance in the solar
 * system is that many times what it is at 1 (the original sizes). Surface gravity and the length of
 * a day stay the same at any size; orbits, trips and years take about √size as long, which is what
 * real physics gives when surface gravity stays the same.
 *
 * <p>The range is set by Minecraft itself. Each face of a planet uses the world's height as "up",
 * from the planet's center to the edge of space, and a world can be at most 4064 blocks tall, which
 * the biggest planets reach at about 10x. Below about 0.25x the smallest bodies would only shrink to
 * the smallest size a face can have (16 blocks from the center).
 */
public final class WorldScale {
	public static final double MIN = 0.25, MAX = 10, DEFAULT = 1.5;

	/** The sizes the slider offers. */
	public static final List<Double> STEPS = List.of(0.25, 0.5, 0.75, 1.0, 1.25, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0);

	/** The largest half-width any body can have at 1x (the biggest generated planets). */
	public static final int LARGEST_BASE_HALF_WIDTH = 192;

	/**
	 * A world height that fits every body of every world up to a size: one dimension type each, in
	 * {@code data/outercraft/dimension_type}. Made with {@link #fits}; checked in the unit tests.
	 *
	 * @param upTo the largest world size this height fits
	 * @param id the dimension type's path under {@code outercraft:}
	 * @param minY lowest block Y
	 * @param maxY highest block Y, exclusive
	 */
	public record Band(double upTo, String id, int minY, int maxY) {
		public int height() {
			return maxY - minY;
		}
	}

	/** Every band, smallest first. The first is the dimension type worlds have had from the start. */
	public static final List<Band> BANDS = List.of(
			new Band(1, "universe", -448, 384),
			new Band(1.5, "universe_150", -224, 448),
			new Band(2, "universe_200", -320, 512),
			new Band(3, "universe_300", -512, 656),
			new Band(4, "universe_400", -704, 800),
			new Band(6, "universe_600", -1088, 1072),
			new Band(8, "universe_800", -1472, 1360),
			new Band(10, "universe_1000", -1856, 1632));

	private WorldScale() {
	}

	/** The smallest world height that fits a world of this size. */
	public static Band band(double scale) {
		for (Band band : BANDS) {
			if (scale <= band.upTo() + 1e-9) {
				return band;
			}
		}

		throw new IllegalArgumentException("World size " + scale + " is above the largest, " + MAX);
	}

	/** A size the slider offers nearest to a given one. */
	public static double nearestStep(double scale) {
		double best = STEPS.get(0);

		for (double step : STEPS) {
			if (Math.abs(step - scale) < Math.abs(best - scale)) {
				best = step;
			}
		}

		return best;
	}

	/** A body's half-width at a size: scaled, then rounded to a whole number of sub-chunks (16 blocks), at least one. */
	public static int halfWidth(int baseHalfWidth, double scale) {
		return Math.max(16, (int) Math.round(baseHalfWidth * scale / 16) * 16);
	}

	/** How many times faster orbits and the speeds that go with them are, and how many times longer they take: √size. */
	public static double speed(double scale) {
		return Math.sqrt(scale);
	}

	/**
	 * How far apart the bodies are, as a share of the usual (asked for on 2026-12-01, so the star and the
	 * moon can look bigger in the sky): the home planet's orbit, the home moon's and the range other planets
	 * orbit in that much nearer or farther, with the star pulling more gently or harder so every year stays
	 * as long. Things look bigger in the sky in proportion as they are nearer; nearer, the moon goes round
	 * faster and eclipses come more often, and fewer planets fit. Chosen when a world is made, with its size.
	 */
	public static final double ORBITS_MIN = 0.5, ORBITS_MAX = 1.5, ORBITS_DEFAULT = 1;

	/** The orbit sizes the slider offers. */
	public static final List<Double> ORBIT_STEPS = List.of(0.5, 0.6, 0.75, 0.9, 1.0, 1.25, 1.5);

	/** A dedicated server's setting for the orbit size of the new world it makes (see {@code DedicatedServerPropertiesMixin}). */
	public static final String SERVER_ORBITS_PROPERTY = "outercraft-orbit-size";

	/** An orbit size the slider offers nearest to a given one. */
	public static double nearestOrbitStep(double orbits) {
		double best = ORBIT_STEPS.get(0);

		for (double step : ORBIT_STEPS) {
			if (Math.abs(step - orbits) < Math.abs(best - orbits)) {
				best = step;
			}
		}

		return best;
	}

	/** A dedicated server's setting for a new world whose players begin on a harsh world ({@link HarshStart}): true or false. */
	public static final String SERVER_HARSH_PROPERTY = "outercraft-harsh-start";

	/** A dedicated server's setting for the size of the new world it makes (see {@code DedicatedServerPropertiesMixin}). */
	public static final String SERVER_PROPERTY = "outercraft-world-size";

	/** Worlds taller than this have the server's view kept short (see {@link #viewCap}). */
	public static final int TALL = 1024;

	/**
	 * The most chunks round each player the server keeps (its view, and how far it runs the world) in a
	 * world this tall: every chunk of a very tall world holds hundreds of sub-chunks, so the view is cut
	 * to keep about as many sub-chunks as a 1024-block world at a view of 16 chunks, but never below 8.
	 * Beyond it, the far-off ground is drawn from the planet's far model. No cap in worlds up to
	 * {@link #TALL} blocks; 13 chunks at 4x, 8 at 10x.
	 */
	public static int viewCap(int height) {
		// The view is 2 times the distance plus 1 chunks across, and holds as many sub-chunks as that squared times the height.
		return height <= TALL ? Integer.MAX_VALUE : Math.max(8, (int) ((33 * Math.sqrt((double) TALL / height) - 1) / 2));
	}

	/**
	 * Whether a band's height fits a body of this half-width: from the body's center (the lowest block of
	 * each face map) up to its ceiling, the top of each face map.
	 */
	public static boolean fits(Band band, int halfWidth) {
		int center = PlotLayout.SURFACE_Y - halfWidth;
		double top = center + BodySpec.ceilingRadius(halfWidth);
		return center >= band.minY() && top < band.maxY();
	}
}
