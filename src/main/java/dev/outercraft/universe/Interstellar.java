package dev.outercraft.universe;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jspecify.annotations.Nullable;

import dev.outercraft.galaxy.Galaxy;

/**
 * Interstellar space (Phase 7c): home's part of the galaxy laid out in the world's −x, −z quarter, far above where any
 * block can be, in space's own axes (the same as every system's star's space), so that nothing turns going between them.
 * There are no blocks and no bodies here, only the stars' places.
 *
 * <p>Out here is full size (Phase 7c.2): each system is here just as it is, out to its edge
 * ({@link PlotLayout.Geometry#spaceRadius}), {@link #PER_PARSEC} blocks to a parsec (a 1x system's edge is 2.5 parsecs
 * from its star). Flying
 * out past a system's edge comes out here just where that puts one, at the same speed; coming into the sphere round a
 * star's place goes into its system just where one is in it. Drawn from here as from inside (see the client's
 * {@code DistantBodies}), nothing jumps either way. Nearest neighbors are some 500,000 to a million blocks apart, a real
 * journey with a Thruster and its fuel; no two systems' spheres meet ({@link Galaxy#apartFor}).
 *
 * <p>Home's star is at ({@link #HOME_X}, {@link #HOME_Y}, {@link #HOME_Z}); the systems whose spheres fit within the
 * quarter and the heights the game allows can be flown to ({@link #reachable}), within some hundreds of parsecs of home.
 * They are the only systems there are: the galaxy's other stars are only drawn in the sky ({@link Universe#systemFor}).
 */
public final class Interstellar {
	/**
	 * Blocks to a parsec out here, at every size: a 1x system's edge is 2.5 parsecs from its star; bigger worlds' systems
	 * are bigger, and their stars are farther apart ({@link Galaxy#apartFor}).
	 */
	public static final double PER_PARSEC = 48_000;
	/** Home's star's place out here. */
	public static final double HOME_X = -15_000_000, HOME_Y = 10_500_000, HOME_Z = -15_000_000;
	/** Where a system's whole sphere must be, to be flown to: in the quarter, clear of its sides, and far above any block. */
	static final double LOW_X = -29_500_000, HIGH_X = -500_000, LOW_Y = 1_000_000, HIGH_Y = 19_500_000;
	/**
	 * Coming in, how far inside its sphere (blocks out here) one has to be to go into a system: leaving puts one just
	 * outside, and turning round there should not go straight back in and out again.
	 */
	public static final double BAND = 2;
	/**
	 * How near a system's place (in edges) it is drawn from out here as itself, fading in from {@link #FADE_SPHERES} as
	 * the sky's point for it fades out; and how near a client is told of its system, to be ready to draw and go into it.
	 */
	public static final double DRAWN_SPHERES = 4, FADE_SPHERES = 2, TOLD_SPHERES = 5;

	private static final Map<Galaxy, Map<Long, Interstellar>> MAPS = new ConcurrentHashMap<>();

	private final Galaxy galaxy;
	/** How many of the galaxy's systems a world has room for (the first ones: see {@link Galaxy#roomFor}). */
	private final int room;
	/** Every system's star's place out here, x, y, z after one another. */
	private final double[] places;
	/** Which systems can be flown to: those the world has room for whose spheres are within bounds. */
	private final java.util.BitSet reachable = new java.util.BitSet();
	private final double edge, perParsec;

	private Interstellar(Galaxy galaxy, int room, double edge) {
		this.galaxy = galaxy;
		this.room = Math.min(room, galaxy.systems().size());
		this.edge = edge;
		this.perParsec = PER_PARSEC;
		this.places = new double[3 * galaxy.systems().size()];
		Vector3d p = new Vector3d();

		for (Galaxy.StarSystem system : galaxy.systems()) {
			toWorld(system, p);
			int i = system.index();
			places[3 * i] = p.x;
			places[3 * i + 1] = p.y;
			places[3 * i + 2] = p.z;

			if (i < this.room && p.x - edge > LOW_X && p.x + edge < HIGH_X && p.z - edge > LOW_X && p.z + edge < HIGH_X && p.y - edge > LOW_Y
					&& p.y + edge < HIGH_Y) {
				reachable.set(i);
			}
		}
	}

	/** Interstellar space for the galaxy of a world's star systems. */
	public static Interstellar of(Universe universe) {
		return of(Galaxy.of(universe), Galaxy.roomFor(universe.scale(), universe.orbits()),
				PlotLayout.Geometry.of(universe.scale(), universe.orbits()).spaceRadius());
	}

	/** Interstellar space for a galaxy, with room for so many systems, in the world being played (its systems' size). */
	public static Interstellar of(Galaxy galaxy, int room) {
		return of(galaxy, room, PlotLayout.geometry().spaceRadius());
	}

	public static Interstellar of(Galaxy galaxy, int room, double edge) {
		return MAPS.computeIfAbsent(galaxy, g -> new ConcurrentHashMap<>()).computeIfAbsent((long) room << 32 | (long) edge, k -> new Interstellar(galaxy, room, edge));
	}

	/** How far a system's edge is from its star, and so its sphere out here, in the world being played. */
	public static double sphere() {
		return PlotLayout.geometry().spaceRadius();
	}

	/** Blocks to a parsec out here, in the world being played. */
	public static double perParsec() {
		return PER_PARSEC;
	}

	/** This map's {@link #sphere}: how far from a star's place its system's edge is. */
	public double edge() {
		return edge;
	}

	/** This map's blocks to a parsec. */
	public double blocksPerParsec() {
		return perParsec;
	}

	/** Whether a system can be flown to. */
	public boolean reachable(int system) {
		return reachable.get(system);
	}

	/** Whether a place is in interstellar space's quarter of the world. */
	public static boolean isIn(double x, double z) {
		return x < 0 && z < 0;
	}

	public Galaxy galaxy() {
		return galaxy;
	}

	public int room() {
		return room;
	}

	/** Where a system's star is out here. */
	public Vector3d place(int system, Vector3d into) {
		return into.set(places[3 * system], places[3 * system + 1], places[3 * system + 2]);
	}

	/** Where a place in the galaxy (parsecs, the galaxy's axes) is out here: home's star at its place. */
	public Vector3d toWorld(Vector3dc inGalaxy, Vector3d into) {
		galaxy.toSpace().transform(new Vector3d(inGalaxy).sub(galaxy.home().position(new Vector3d())), into);
		return into.mul(perParsec).add(HOME_X, HOME_Y, HOME_Z);
	}

	private Vector3d toWorld(Galaxy.StarSystem system, Vector3d into) {
		return toWorld(system.position(new Vector3d()), into);
	}

	/** Where a place out here is in the galaxy: parsecs, in the galaxy's axes. */
	public Vector3d galaxyAt(double x, double y, double z, Vector3d into) {
		into.set(x - HOME_X, y - HOME_Y, z - HOME_Z).div(perParsec);
		return galaxy.toSpace().transformTranspose(into).add(galaxy.home().position(new Vector3d()));
	}

	/**
	 * The system whose sphere a place out here is far enough into to go into it ({@link #BAND} inside its edge), if it
	 * can be flown to; -1 if none.
	 */
	public int within(double x, double y, double z) {
		int best = -1;
		double nearest = (edge - BAND) * (edge - BAND);

		for (int i = reachable.nextSetBit(0); i >= 0; i = reachable.nextSetBit(i + 1)) {
			double dx = places[3 * i] - x, dy = places[3 * i + 1] - y, dz = places[3 * i + 2] - z, d = dx * dx + dy * dy + dz * dz;

			if (d < nearest) {
				nearest = d;
				best = i;
			}
		}

		return best;
	}

	/** The nearest system to a place out here that can be flown to; -1 if none can. */
	public int nearest(double x, double y, double z) {
		int best = -1;
		double nearest = Double.POSITIVE_INFINITY;

		for (int i = reachable.nextSetBit(0); i >= 0; i = reachable.nextSetBit(i + 1)) {
			double dx = places[3 * i] - x, dy = places[3 * i + 1] - y, dz = places[3 * i + 2] - z, d = dx * dx + dy * dy + dz * dz;

			if (d < nearest) {
				nearest = d;
				best = i;
			}
		}

		return best;
	}

	/** In {@link #inSights}, how far (in edges) counts as much against a star as being at the edge of one's sights. */
	static final double SIGHTS_REACH = 20;

	/**
	 * The system that can be gone into in one's sights from a place out here, within {@code most} radians of straight ahead;
	 * -1 if none. Of those, the one nearest straight ahead counting its distance too, so that a star close by just off the
	 * crosshair is named before one far off right on it.
	 */
	public int inSights(Vector3dc from, Vector3dc ahead, double most) {
		int best = -1;
		double cosMost = Math.cos(most), bestScore = Double.POSITIVE_INFINITY;
		Vector3d look = new Vector3d(ahead).normalize();

		for (int i = reachable.nextSetBit(0); i >= 0; i = reachable.nextSetBit(i + 1)) {
			double dx = places[3 * i] - from.x(), dy = places[3 * i + 1] - from.y(), dz = places[3 * i + 2] - from.z();
			double length = Math.sqrt(dx * dx + dy * dy + dz * dz);

			if (length < 1e-6) {
				continue;
			}

			double cos = (dx * look.x + dy * look.y + dz * look.z) / length;

			if (cos < cosMost) {
				continue;
			}

			double score = Math.acos(Math.min(cos, 1)) / most + length / (SIGHTS_REACH * edge);

			if (score < bestScore) {
				bestScore = score;
				best = i;
			}
		}

		return best;
	}

	/** Where a place in a system's star's space ({@code fromStar}, blocks from the star, space's axes) is out here: as far from its place. */
	public Vector3d outOf(int system, Vector3dc fromStar, Vector3d into) {
		return place(system, into).add(fromStar);
	}

	/** Where a place out here ({@code fromPlace}, from a system's place) is in that system: in its star's space (a place in the world). */
	public static Vector3d into(BodySpec star, Vector3dc fromPlace, Vector3d into) {
		return star.spaceTransform().bodyToPlot(new Vector3d(fromPlace), into);
	}

	/** Whether a place in a star's space is past its system's edge. */
	public static boolean pastEdge(Frame frame, double x, double y, double z) {
		if (!frame.isSpace() || !frame.body().isStar()) {
			return false;
		}

		return frame.transform().plotToBody(new Vector3d(x, y, z), new Vector3d()).length() > PlotLayout.geometry().spaceRadius();
	}

	/** The system out here nearest the place, or null when nothing can be gone into. */
	public Galaxy.@Nullable StarSystem nearestSystem(double x, double y, double z) {
		int n = nearest(x, y, z);
		return n < 0 ? null : galaxy.systems().get(n);
	}
}
