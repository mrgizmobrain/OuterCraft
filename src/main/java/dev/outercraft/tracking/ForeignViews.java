package dev.outercraft.tracking;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.LongPredicate;
import java.util.function.LongToDoubleFunction;

import org.joml.Vector3d;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import dev.outercraft.handoff.Handoff;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.Universe;
import dev.outercraft.worldgen.AsteroidField;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * Works out which chunks of <em>other</em> faces a player should receive.
 *
 * <p>A player standing near a cube edge can see the neighboring face, but that face's blocks live
 * in a different plot thousands of blocks away, far outside the normal view distance. This finds the
 * chunks of those plots that are physically close to the player, so the server can send them too.
 */
public final class ForeignViews {
	/**
	 * Largest radius, in chunks, of an orbiting plot sent to a player coming up to it from space. (The
	 * other faces of the body a player is on are sent as far as they can see, the same as their own.)
	 */
	public static final int MAX_RADIUS_CHUNKS = 8;

	/**
	 * How far off, in blocks, the face on the far side of a body is sent: only on a small moon, where it is soon walked to, and
	 * near the core. (From anywhere on the ground the body itself hides it; with a long view it was a sixth of all that was loaded.)
	 */
	public static final int FAR_SIDE = 160;

	/**
	 * A face over an edge no farther off than this, in blocks, is sent as far as the player sees, though the edge hides it: so
	 * that it is all there when they cross. From twice as far off on, it comes a little at a time as they near the edge, from the
	 * spot of it nearest them outward. (Until 2026-12-23 it was sent from anywhere within sight, straight through the ground: in the
	 * middle of a face, the four round it too, and with a long view all of them. That was five times what the game loads round a
	 * player in a world of its own.)
	 */
	public static final int APPROACH = 96;

	/**
	 * What lies under a neighboring face's ground counts only this near, in blocks, and as much farther as the player is under
	 * theirs: from the ground it is hidden, though deep down, where the faces meet, it is all round them.
	 */
	private static final int UNDERGROUND = 96;

	/** No chunk past a face's edge found to hold blocks (see {@link BlockColumns}). */
	private static final LongPredicate NONE_BUILT = chunk -> false;

	private ForeignViews() {
	}

	/** Packs chunk coordinates the same way Minecraft's {@code ChunkPos.pack} does. */
	public static long pack(int chunkX, int chunkZ) {
		return (chunkX & 0xFFFFFFFFL) | ((chunkZ & 0xFFFFFFFFL) << 32);
	}

	/**
	 * How far outside an orbiting plot's reach, in blocks, a player in space starts being sent its
	 * chunks: enough that its rock is there and solid by the time they arrive, even at rocket speed.
	 */
	public static final int PLOT_PRELOAD = 160;

	/** {@link #compute(Universe, double, double, double, int, double)} at time 0 (orbiting plots are wherever they are then). */
	public static LongSet compute(Universe universe, double x, double y, double z, int radiusChunks) {
		return compute(universe, x, y, z, radiusChunks, 0);
	}

	/**
	 * @param x player position in world (plot) coordinates
	 * @param radiusChunks how far around the player to include, in chunks
	 * @param t universe time in game ticks, which places orbiting plots
	 * @return packed positions of the chunks of other faces of the same body that are within range, or
	 *     for a player in a body's space, of the part of any orbiting plot they are coming up to
	 */
	public static LongSet compute(Universe universe, double x, double y, double z, int radiusChunks, double t) {
		return compute(universe, x, y, z, 0, 0, 0, radiusChunks, t);
	}

	/**
	 * How far ahead along a player's path, in ticks, what they are heading for is sent: an orbiting
	 * plot, or the ground where their path comes down through a ceiling. Out in space nothing limits
	 * speed, and the server needs time to make and send it before they arrive.
	 */
	public static final int AHEAD_TICKS = 100;

	/**
	 * {@link #compute(Universe, double, double, double, int, double)} for a player moving at (vx, vy, vz)
	 * blocks a tick: in space, also what lies ahead on their path in the next {@link #AHEAD_TICKS}.
	 */
	public static LongSet compute(Universe universe, double x, double y, double z, double vx, double vy, double vz, int radiusChunks, double t) {
		return compute(universe, x, y, z, vx, vy, vz, radiusChunks, 0, t, NONE_BUILT);
	}

	/**
	 * {@link #compute(Universe, double, double, double, double, double, double, int, double)}, with the chunks past the faces'
	 * edges that have been found to hold blocks, and those beside them ({@link BlockColumns#built}).
	 *
	 * @param simulated how far round a player, in blocks, the world goes on (the simulation distance): a neighboring face as
	 *     far as that by the way they would walk is sent wherever they are
	 */
	public static LongSet compute(Universe universe, double x, double y, double z, double vx, double vy, double vz, int radiusChunks, int simulated, double t, LongPredicate built) {
		LongSet result = new LongOpenHashSet();
		int blockX = (int) Math.floor(x), blockZ = (int) Math.floor(z);
		BodySpec body = universe.bodyAt(blockX, blockZ);

		if (body == null) {
			BodySpec around = universe.spaceBodyAt(x, y, z);

			if (around != null) {
				Vector3d velocity = new Vector3d(vx, vy, vz);
				approachingPlots(universe, around, x, y, z, velocity, Math.min(radiusChunks, MAX_RADIUS_CHUNKS), t, result);
				approachingGround(universe, around, x, y, z, velocity, t, result);
				groundBelow(universe, around, x, y, z, radiusChunks, t, built, result);
			}

			return result;
		}

		int view = radiusChunks * 16;
		// The box of sections the game draws round the player: chunks as far as the view distance and one more
		// (its grace, see ChunkTrackingView.isInViewDistance), and as many sections above and below the player's.
		int across = (radiusChunks + 1) * 16, upDown = (radiusChunks + 1) * 16;
		int r = body.halfWidth();
		PlanetTerrain terrain = PlanetTerrain.of(body);
		CubeFace here = body.geometry().faceAt(blockX);
		FaceTransform from = body.faceTransform(here);
		Vector3d inBody = from.plotToBody(new Vector3d(x, y, z), new Vector3d());
		Vector3d mapped = new Vector3d();
		int groundHere = terrain.groundOffset(here, blockX - from.originX(), blockZ - from.originZ());
		double height = y - from.originY(), buried = groundHere == PlanetTerrain.NO_GROUND ? 0 : Math.max(0, r + groundHere - height);

		// Coming down fast from space, the ground where the path reaches it stays sent until they get
		// there: the view round where they are now, high up, need not reach it.
		Vector3d velocity = from.directionToBody(new Vector3d(vx, vy, vz), new Vector3d());

		if (velocity.length() > Handoff.SWEEP_FROM) {
			landing(body, inBody, velocity.normalize(new Vector3d()), velocity.length() * AHEAD_TICKS, result);
		}

		// The far side of the body is included too when it is close enough, which happens on small moons
		// (then the whole body is loaded, and walking onto another face needs nothing new) and deep down
		// near any body's core, where all six faces meet.
		for (CubeFace face : CubeFace.ALL) {
			if (face == here) {
				continue;
			}

			FaceTransform to = body.faceTransform(face);
			to.bodyToPlot(inBody, mapped);
			double ly = mapped.y - to.originY();
			boolean farSide = face == here.opposite();
			// How far in from the edge the player is, and how far off cells under the ground count.
			double in = Math.max(0, Math.min(r, height) - ly);
			double reach = farSide ? Math.min(view, FAR_SIDE) : Math.min(view, UNDERGROUND + buried);

			// A face owns the cells at least as far out along its axis as along either other axis: a
			// pyramid from the center out. Deep down, as near the core, every face's pyramid is close, but
			// none of their surfaces; how far the player is from the pyramid is what counts.
			if (ly < -(farSide ? reach : upDown)) {
				continue;
			}

			// The box the game draws, in this face's own axes: the player's up and down is one of them.
			double[] box = new double[3];
			int towardHere = -1, towardSign = 0;

			for (int axis = 0; axis < 3; axis++) {
				Rot90 toBody = face.localToBody(), toHere = here.bodyToLocal();
				double bx = toBody.applyX(axis == 0 ? 1 : 0, axis == 1 ? 1 : 0, axis == 2 ? 1 : 0);
				double by = toBody.applyY(axis == 0 ? 1 : 0, axis == 1 ? 1 : 0, axis == 2 ? 1 : 0);
				double bz = toBody.applyZ(axis == 0 ? 1 : 0, axis == 1 ? 1 : 0, axis == 2 ? 1 : 0);
				double upHere = toHere.applyY(bx, by, bz);
				box[axis] = Math.abs(upHere) > 0.5 ? upDown : across;

				if (axis != 1 && Math.abs(upHere) > 0.5) {
					towardHere = axis;
					towardSign = upHere > 0 ? 1 : -1;
				}
			}

			double lx = mapped.x - to.originX(), lz = mapped.z - to.originZ();
			// Of a neighboring face (one of whose sideways axes is the player's up), the cells under the edge are
			// seen only along sight lines over the player's own face's ground.
			Horizon horizon = farSide ? null : new Horizon(terrain, here, face, towardHere, x - from.originX(), height, z - from.originZ());
			// (The box holds all that is within the view distance too.)
			int minCx = Math.floorDiv((int) Math.floor(mapped.x - box[0]), 16), maxCx = Math.floorDiv((int) Math.floor(mapped.x + box[0]), 16);
			int minCz = Math.floorDiv((int) Math.floor(mapped.z - box[2]), 16), maxCz = Math.floorDiv((int) Math.floor(mapped.z + box[2]), 16);
			LongOpenHashSet seen = new LongOpenHashSet();

			for (int cx = minCx; cx <= maxCx; cx++) {
				for (int cz = minCz; cz <= maxCz; cz++) {
					// Chunks of the face's square of ground, and past its edge those where something leans out over it
					// (above ground a face's territory leans outward: hills near an edge, things built there).
					int cLx = cx * 16 - to.originX(), cLz = cz * 16 - to.originZ();
					// (Close by, there or not: someone may be about to build there.)
					double most = BlockColumns.pastEdge(r, cLx, cLz) < 16 || built.test(pack(cx, cz)) ? Double.MAX_VALUE : Math.min(view, 16 * BlockColumns.NEAR);

					if (Math.max(Math.max(cLx - lx, lx - cLx - 16), Math.max(cLz - lz, lz - cLz - 16)) > most) {
						continue;
					}

					double nearest = nearestOwned(lx, ly, lz, cLx, cLz);

					if (nearest > most) {
						continue;
					}

					// Near the player through the ground too; near as they would walk there; or in the box the game draws,
					// and seen there: a column's cells under its ground are hidden in it.
					if (nearest <= reach || !farSide && nearest <= view && isNextOver(view, simulated, r, in, towardHere == 0 ? lz : lx,
							towardHere == 0 ? cLx : cLz, towardHere == 0 ? cLz : cLx, towardSign)) {
						seen.add(pack(cx, cz));
					} else if (!farSide && ly - box[1] <= r + 2 * terrain.maxRise() + 32
							&& ownsInBox(lx, ly, lz, box, cLx, cLz, towardHere, towardSign, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
						int ground = ground(terrain, face, cx, cz, cLx, cLz);
						double lowest = horizon.lowestSeen(towardHere == 0 ? cLz : cLx, highest(terrain, ground) + TREES);

						if (ownsInBox(lx, ly, lz, box, cLx, cLz, towardHere, towardSign, lowest, r - 1 + lowest(terrain, ground))) {
							seen.add(pack(cx, cz));
						}
					}
				}
			}

			withNeighbors(universe, seen, built, result);
		}

		return result;
	}

	/**
	 * Whether a chunk column of a face over an edge is sent for what is about to happen, hidden by the edge or not: near enough,
	 * by the way one would walk there, that the world goes on there, or near the spot they would cross at (see {@link #APPROACH}).
	 *
	 * @param view how far the player sees, in blocks
	 * @param in how far they are from the edge
	 * @param at where they are along it
	 * @param toward where the column starts along the axis across the edge ({@code towardSign}: which way the edge is)
	 * @param aside where it starts along the edge
	 */
	private static boolean isNextOver(int view, int simulated, int r, double in, double at, int toward, int aside, int towardSign) {
		double down = Math.max(0, r - (towardSign > 0 ? toward + 16 : -toward)), along = Math.max(0, Math.max(aside - at, at - aside - 16));
		return Math.hypot(in + down, along) < Math.min(view, simulated) || Math.hypot(down, along) < view * Math.min(1, 2 - in / APPROACH);
	}

	/**
	 * Adds these chunks of a face, and those round each: the client builds a chunk once all eight round it are there with their
	 * light, as the game does. (Until 2026-12-23 it had to build each by itself, for want of those past the rim of what is
	 * seen, and again as each of its neighbors came: up to nine times over, just after crossing an edge.)
	 */
	private static void withNeighbors(Universe universe, LongSet seen, LongPredicate built, LongSet result) {
		result.addAll(seen);

		for (LongIterator it = seen.iterator(); it.hasNext();) {
			long chunk = it.nextLong();
			int cx = (int) chunk, cz = (int) (chunk >> 32);

			for (int dx = -1; dx <= 1; dx++) {
				for (int dz = -1; dz <= 1; dz++) {
					long beside = pack(cx + dx, cz + dz);

					if (!result.contains(beside) && BlockColumns.wanted(universe, cx + dx, cz + dz, Integer.MAX_VALUE, built)) {
						result.add(beside);
					}
				}
			}
		}
	}

	/**
	 * Whether the chunk column starting at (cLx, cLz) of a face's local space holds cells the face owns
	 * inside a box round the point (lx, ly, lz) reaching {@code box} each way along the face's axes. For a
	 * neighboring face of the player's, whose sideways axis {@code toward} (sign {@code towardSign}) is the
	 * player's up, only those at least {@code lowest} high along it count; and only those at least
	 * {@code groundTop} high (the column's own height) at all.
	 */
	static boolean ownsInBox(double lx, double ly, double lz, double[] box, int cLx, int cLz, int toward, int towardSign, double lowest, double groundTop) {
		double x0 = Math.max(cLx, lx - box[0]), x1 = Math.min(cLx + 16, lx + box[0]);
		double z0 = Math.max(cLz, lz - box[2]), z1 = Math.min(cLz + 16, lz + box[2]);

		if (toward == 0) {
			x0 = towardSign > 0 ? Math.max(x0, lowest) : x0;
			x1 = towardSign < 0 ? Math.min(x1, -lowest) : x1;
		} else if (toward == 2) {
			z0 = towardSign > 0 ? Math.max(z0, lowest) : z0;
			z1 = towardSign < 0 ? Math.min(z1, -lowest) : z1;
		}

		if (x0 > x1 || z0 > z1) {
			return false;
		}

		// Over a spot the face owns the cells at least as high as the spot is far out either way (a block's give for those on its edges).
		double nearestX = x0 <= 0 && x1 >= 0 ? 0 : Math.min(Math.abs(x0), Math.abs(x1));
		double nearestZ = z0 <= 0 && z1 >= 0 ? 0 : Math.min(Math.abs(z0), Math.abs(z1));
		return Math.max(Math.max(nearestX, nearestZ) - 1, groundTop) <= ly + box[1];
	}

	/**
	 * What a player on a face sees past the edge it shares with a neighboring face: how steeply down they can look over the ground
	 * between, toward each chunk along the edge. (A chunk of it counts as low as its lowest ground, and a sea as its surface.) What
	 * lies under the edge is hidden but for what stands out far, or is seen from high up, or where a valley opens at it.
	 */
	private static final class Horizon {
		/** How far over their feet, in blocks, a player's eyes may be: with room for a jump, and for the way till this is worked out again. */
		private static final int EYES = 4;

		private final PlanetTerrain terrain;
		private final CubeFace here;
		private final FaceTransform map;
		private final int r;
		/** Whether the edge runs along this face's z axis, else its x axis, and which way along the other one it is. */
		private final boolean alongZ;
		private final int side;
		/** Whether the neighbor's axis along the edge goes the same way as this face's (1), or the other (-1). */
		private final int sameWay;
		/** How far the player is from the edge, where along it, and how high their eyes are over the nominal surface. */
		private final double away, along, eyes;
		/** How many blocks down a sight line can go for each it goes out, toward each chunk along the edge; NaN till it is asked for. */
		private final double[] falls;

		Horizon(PlanetTerrain terrain, CubeFace here, CubeFace other, int towardHere, double lx, double height, double lz) {
			this.terrain = terrain;
			this.here = here;
			map = terrain.body().faceTransform(here);
			r = terrain.body().halfWidth();
			Rot90 toLocal = here.bodyToLocal(), toBody = other.localToBody();
			// The neighbor's up, in this face's axes: which way the edge is.
			double ux = toLocal.applyX(toBody.applyX(0, 1, 0), toBody.applyY(0, 1, 0), toBody.applyZ(0, 1, 0));
			double uz = toLocal.applyZ(toBody.applyX(0, 1, 0), toBody.applyY(0, 1, 0), toBody.applyZ(0, 1, 0));
			alongZ = Math.abs(ux) > 0.5;
			side = (alongZ ? ux : uz) > 0 ? 1 : -1;
			// Of the neighbor's own sideways axes, the one along the edge.
			double ox = towardHere == 0 ? 0 : 1, oz = towardHere == 0 ? 1 : 0;
			double bx = toBody.applyX(ox, 0, oz), by = toBody.applyY(ox, 0, oz), bz = toBody.applyZ(ox, 0, oz);
			sameWay = (alongZ ? toLocal.applyZ(bx, by, bz) : toLocal.applyX(bx, by, bz)) > 0 ? 1 : -1;
			away = r - side * (alongZ ? lx : lz);
			along = alongZ ? lz : lx;
			eyes = height + EYES - r;
			falls = new double[2 * r / 16];
			Arrays.fill(falls, Double.NaN);
		}

		/**
		 * How far down, along this face's up axis, a chunk column of the neighbor's is seen that starts {@code aside} along the edge
		 * (in the neighbor's space), and of which nothing stands higher than this over the neighbor's nominal surface.
		 */
		double lowestSeen(int aside, int highest) {
			double off = away + highest;

			// Past the edge, or in a valley that opens at it: straight down along the neighbor.
			if (away <= 0 || off <= 0) {
				return Double.NEGATIVE_INFINITY;
			}

			// Where the sight lines to it cross the edge: about abreast of it, and nearer to the player for what stands out.
			double from = (sameWay > 0 ? aside : -aside - 16) - along, to = from + 16, share = Math.min(1, away / off);
			int first = chunk(Math.min(from, from * share)) - 1, last = chunk(Math.max(to, to * share)) + 1;
			double fall = Double.NEGATIVE_INFINITY;

			for (int i = Math.clamp(first, 0, falls.length - 1); i <= Math.clamp(last, 0, falls.length - 1); i++) {
				fall = Math.max(fall, fall(i));
			}

			return r + eyes - fall * Math.hypot(off, fall > 0 ? Math.max(-from, to) : Math.max(0, Math.max(from, -to)));
		}

		/** Which chunk along the edge is this far along it from the player, counted from its end. */
		private int chunk(double offset) {
			return (int) Math.floor((along + offset + r) / 16);
		}

		private double fall(int i) {
			if (Double.isNaN(falls[i])) {
				double aside = 16 * i + 8 - r - along, far = Math.hypot(away, aside), fall = Double.MAX_VALUE;

				for (double s = 8; s < far; s += 16) {
					int across = (int) Math.floor(side * (r - away + away * s / far)), beside = (int) Math.floor(along + aside * s / far);
					int cx = Math.floorDiv(map.originX() + (alongZ ? across : beside), 16), cz = Math.floorDiv(map.originZ() + (alongZ ? beside : across), 16);
					int ground = ground(terrain, here, cx, cz, cx * 16 - map.originX(), cz * 16 - map.originZ());

					if (ground != NO_GROUND) {
						fall = Math.min(fall, (eyes - (terrain.hasSeas() ? Math.max((short) ground, PlanetTerrain.SEA_LEVEL_OFFSET) : (short) ground)) / s);
					}
				}

				falls[i] = fall;
			}

			return falls[i];
		}
	}

	/** Each body's columns' lowest and highest ground (see {@link #ground}), by chunk position, as the seed has it. */
	private static final Map<PlanetTerrain, Long2IntOpenHashMap> GROUND = new WeakHashMap<>();
	/** How far over or under what is looked up of a column's ground the rest of it may be, and how high trees may stand on it, in blocks. */
	private static final int BETWEEN = 6, TREES = 16;
	/** What {@link #ground} says of a chunk column with no ground of its own: past the face's edge, or in a valley that opens at it. */
	private static final int NO_GROUND = 0x8000;

	/**
	 * How high the ground of a chunk column goes, in blocks from the face's nominal surface, as the seed has it (at its corners and
	 * middle, and {@link #BETWEEN} for what lies between): the highest in the upper 16 bits, the lowest in the lower.
	 */
	private static int ground(PlanetTerrain terrain, CubeFace face, int cx, int cz, int cLx, int cLz) {
		Long2IntOpenHashMap known;

		synchronized (GROUND) {
			known = GROUND.computeIfAbsent(terrain, t -> new Long2IntOpenHashMap());
		}

		long key = pack(cx, cz);

		synchronized (known) {
			if (known.containsKey(key)) {
				return known.get(key);
			}
		}

		int r = terrain.body().halfWidth(), lowest = Integer.MAX_VALUE, highest = Integer.MIN_VALUE;

		for (int[] spot : new int[][] {{0, 0}, {15, 0}, {0, 15}, {15, 15}, {8, 8}}) {
			int x = cLx + spot[0], z = cLz + spot[1], ground = terrain.groundOffset(face, x, z);

			// (Ground deeper than the spot is near the edge is the other face's.)
			if (ground != PlanetTerrain.NO_GROUND && r + ground >= Math.max(Math.abs(x + 0.5), Math.abs(z + 0.5)) - 1) {
				lowest = Math.min(lowest, ground - BETWEEN);
				highest = Math.max(highest, ground + BETWEEN);
			}
		}

		int both = lowest == Integer.MAX_VALUE ? NO_GROUND : highest << 16 | lowest & 0xFFFF;

		synchronized (known) {
			known.put(key, both);
		}

		return both;
	}

	/** The lowest top of a chunk column's ground (see {@link #ground}): its cells below are buried. Its sea's level, or the nominal surface, if it has none. */
	private static int lowest(PlanetTerrain terrain, int ground) {
		return ground == NO_GROUND ? highest(terrain, ground) : (short) ground;
	}

	/** The highest top of a chunk column's ground, or its sea's. */
	private static int highest(PlanetTerrain terrain, int ground) {
		if (terrain.hasSeas()) {
			return ground == NO_GROUND ? PlanetTerrain.SEA_LEVEL_OFFSET : Math.max(PlanetTerrain.SEA_LEVEL_OFFSET, ground >> 16);
		}

		return ground == NO_GROUND ? 0 : ground >> 16;
	}

	/**
	 * How far, in blocks, the cells of a chunk (packed) are from a player at (x, y, z): of the body the player is on, or the
	 * one whose space they are in, turned as it is at time {@code t}. A chunk of anything else counts as 0 off (an orbiting
	 * plot's, sent only to someone nearly there).
	 */
	public static LongToDoubleFunction distanceFrom(Universe universe, double x, double y, double z, double t) {
		BodySpec on = universe.bodyAt((int) Math.floor(x), (int) Math.floor(z)), body = on != null ? on : universe.spaceBodyAt(x, y, z);

		if (body == null) {
			return chunk -> 0;
		}

		Vector3d inBody = on != null ? body.faceTransform(body.geometry().faceAt((int) Math.floor(x))).plotToBody(new Vector3d(x, y, z), new Vector3d())
				: body.spin().toBody(body.spaceTransform().plotToBody(new Vector3d(x, y, z), new Vector3d()), t, new Vector3d());
		// Where the player is in each of the body's maps, worked out as they come up.
		Map<CubeFace, Vector3d> mapped = new EnumMap<>(CubeFace.class);
		return chunk -> {
			int blockX = (int) chunk * 16, blockZ = (int) (chunk >> 32) * 16;

			if (universe.bodyAt(blockX + 8, blockZ + 8) != body) {
				return 0;
			}

			CubeFace face = body.geometry().faceAt(blockX + 8);
			FaceTransform map = body.faceTransform(face);
			Vector3d at = mapped.computeIfAbsent(face, f -> map.bodyToPlot(inBody, new Vector3d()).sub(map.originX(), map.originY(), map.originZ()));
			return nearestOwned(at.x, at.y, at.z, blockX - map.originX(), blockZ - map.originZ());
		};
	}

	/** Of these chunks, those no farther off by {@code distance} than this. */
	public static LongSet within(LongSet chunks, LongToDoubleFunction distance, double blocks) {
		LongSet near = new LongOpenHashSet();

		for (LongIterator it = chunks.iterator(); it.hasNext();) {
			long chunk = it.nextLong();

			if (distance.applyAsDouble(chunk) <= blocks) {
				near.add(chunk);
			}
		}

		return near;
	}

	/**
	 * At least how far a point (lx, ly, lz) of a face's local space is from the cells that face owns in
	 * the chunk column starting at (cLx, cLz) (a block less, for cells on the edges themselves). A face owns the cells at
	 * least as high as they are far out sideways, so over each spot (x, z) of the column the nearest owned cell is at height
	 * max(ly, |x|, |z|).
	 */
	static double nearestOwned(double lx, double ly, double lz, int cLx, int cLz) {
		// (The same on either side of the middle: as if the point were at positive x and z.)
		double x = Math.abs(lx), z = Math.abs(lz), x0 = lx < 0 ? -cLx - 16 : cLx, z0 = lz < 0 ? -cLz - 16 : cLz;
		// Of the cells no farther out sideways than some m (and so, those farthest out, that high), the nearest is at the spot
		// nearest the point, m high. That distance has one lowest value over m: at its least, where it is level with any of
		// the two ways across that still changes with m, or where one stops changing, at the column's side.
		double least = Math.max(ly, Math.max(Math.max(x0, -x0 - 16), Math.max(z0, -z0 - 16)));
		double best = apart(x, ly, z, x0, z0, least);
		best = Math.min(best, apart(x, ly, z, x0, z0, Math.max(least, (x + ly) / 2)));
		best = Math.min(best, apart(x, ly, z, x0, z0, Math.max(least, (z + ly) / 2)));
		best = Math.min(best, apart(x, ly, z, x0, z0, Math.max(least, (x + z + ly) / 3)));
		best = Math.min(best, apart(x, ly, z, x0, z0, Math.max(least, x0 + 16)));
		best = Math.min(best, apart(x, ly, z, x0, z0, Math.max(least, z0 + 16)));
		return Math.max(0, Math.sqrt(best) - 1);
	}

	/** The square of how far a point is from the nearest cell of a column (starting at (x0, z0)) no farther out sideways than {@code m} and that high. */
	private static double apart(double x, double y, double z, double x0, double z0, double m) {
		double dx = Math.max(Math.max(x0, -m), Math.min(Math.min(x0 + 16, m), x)) - x, dz = Math.max(Math.max(z0, -m), Math.min(Math.min(z0 + 16, m), z)) - z;
		return dx * dx + dz * dz + (m - y) * (m - y);
	}

	/**
	 * For a player in a body's space within {@link #PLOT_PRELOAD} of an orbiting plot's reach, or whose
	 * path goes into its reach within {@link #AHEAD_TICKS}: the plot's chunks around where they would
	 * come in (the point of its reach nearest them, or where their path goes in), as far as it has blocks.
	 */
	private static void approachingPlots(Universe universe, BodySpec body, double x, double y, double z, Vector3d velocity, int radiusChunks, double t, LongSet result) {
		Vector3d player = body.spaceTransform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		Vector3d fromMiddle = new Vector3d(), middleSpeed = new Vector3d();

		for (OrbitingPlot plot : universe.plotsAround(body)) {
			player.sub(plot.offset(body, t, fromMiddle), fromMiddle);
			double distance = fromMiddle.length();

			if (distance > plot.reach() + PLOT_PRELOAD) {
				// Coming in fast: where the path, seen from the plot, goes into its reach.
				Vector3d ahead = velocity.sub(plot.velocity(body, t, middleSpeed), new Vector3d()).mul(AHEAD_TICKS);
				double along = Handoff.entry(fromMiddle, ahead, new Vector3d(), plot.reach());

				if (!Double.isFinite(along)) {
					continue;
				}

				fromMiddle.fma(along, ahead);
				// So fast that it is through the cluster in a few ticks: every rock on the way, too.
				rocksAlong(plot, fromMiddle, ahead, result);
			} else if (distance > plot.reach()) {
				fromMiddle.mul(plot.reach() / distance);
			}

			FaceTransform middle = plot.transform();
			double entryX = middle.originX() + fromMiddle.x, entryZ = middle.originZ() + fromMiddle.z;
			int reach = radiusChunks * 16, built = plot.buildRadius() + 16;
			int minCx = Math.floorDiv((int) Math.floor(entryX) - reach, 16), maxCx = Math.floorDiv((int) Math.floor(entryX) + reach, 16);
			int minCz = Math.floorDiv((int) Math.floor(entryZ) - reach, 16), maxCz = Math.floorDiv((int) Math.floor(entryZ) + reach, 16);

			for (int cx = minCx; cx <= maxCx; cx++) {
				for (int cz = minCz; cz <= maxCz; cz++) {
					// Only columns that can hold any of its blocks.
					double dx = Math.clamp(middle.originX(), cx * 16, cx * 16 + 16) - middle.originX();
					double dz = Math.clamp(middle.originZ(), cz * 16, cz * 16 + 16) - middle.originZ();

					if (dx * dx + dz * dz < (double) built * built) {
						result.add(pack(cx, cz));
					}
				}
			}
		}
	}

	/**
	 * For a player in a body's space whose path comes down through the ceiling of that body or of one
	 * of its moons (in the star's space, its planets) within {@link #AHEAD_TICKS}, fast enough that the
	 * ground might not be there in time otherwise: the chunks of the face maps where the path reaches
	 * the ground, and just before. Slower than that, they load in time after the crossing, as always.
	 */
	private static void approachingGround(Universe universe, BodySpec around, double x, double y, double z, Vector3d velocity, double t, LongSet result) {
		if (velocity.length() <= Handoff.SWEEP_FROM) {
			return;
		}

		Vector3d player = around.spaceTransform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		List<BodySpec> bodies = new ArrayList<>(universe.children(around));

		if (around.hasSurface()) {
			bodies.add(around);
		}

		Vector3d center = new Vector3d(), drift = new Vector3d();

		for (BodySpec body : bodies) {
			if (body == around) {
				center.zero();
				drift.zero();
			} else {
				universe.relativeState(body, around, t, center, drift);
			}

			// Seen from the body, which way the player is going and how far they get.
			Vector3d from = player.sub(center, new Vector3d());
			Vector3d ahead = velocity.sub(drift, new Vector3d()).mul(AHEAD_TICKS);
			double along = Handoff.entry(from, ahead, new Vector3d(), body.ceilingRadius());

			if (Double.isFinite(along)) {
				// Into the body's own axes, which turn with it: where it will be under them when they arrive.
				Vector3d entry = body.spin().toBody(from.fma(along, ahead, new Vector3d()), t, new Vector3d());
				Vector3d down = body.spin().toBody(ahead.normalize(new Vector3d()), t, new Vector3d());
				landing(body, entry, down, 2 * body.ceilingRadius(), result);
			}
		}
	}

	/**
	 * Up to how far from a body's center, in its ceilings ({@link BodySpec#ceilingRadius}), a player in
	 * its space is still sent the ground below them (past it, its far model stands in for it).
	 */
	public static final double GROUND_FROM_SPACE = 2;

	/**
	 * For a player in a body's space not far above it: the chunks of the faces below them, as far round
	 * the spot under them as they would see standing there, so the real ground (what is built on it, its
	 * lights) is seen from orbit as it is from the ground. The client draws them turned into place.
	 */
	private static void groundBelow(Universe universe, BodySpec body, double x, double y, double z, int radiusChunks, double t, LongPredicate built, LongSet result) {
		if (!body.hasSurface() || radiusChunks <= 0) {
			return;
		}

		// Where the player is in the body's own axes, which turn with it: what is under them now.
		Vector3d inBody = body.spin().toBody(body.spaceTransform().plotToBody(new Vector3d(x, y, z), new Vector3d()), t, new Vector3d());

		if (inBody.length() > GROUND_FROM_SPACE * body.ceilingRadius()) {
			return;
		}

		int reach = radiusChunks * 16;
		Vector3d mapped = new Vector3d();

		for (CubeFace face : CubeFace.ALL) {
			FaceTransform to = body.faceTransform(face);
			to.bodyToPlot(inBody, mapped);
			double lx = mapped.x - to.originX(), ly = mapped.y - to.originY(), lz = mapped.z - to.originZ();

			// Only faces they are over, or near enough over (a face's cells are a pyramid from the center out).
			if (ly <= 0 || Math.max(Math.abs(lx), Math.abs(lz)) - ly > reach) {
				continue;
			}

			int minCx = Math.floorDiv((int) Math.floor(mapped.x) - reach, 16), maxCx = Math.floorDiv((int) Math.floor(mapped.x) + reach, 16);
			int minCz = Math.floorDiv((int) Math.floor(mapped.z) - reach, 16), maxCz = Math.floorDiv((int) Math.floor(mapped.z) + reach, 16);

			for (int cx = minCx; cx <= maxCx; cx++) {
				for (int cz = minCz; cz <= maxCz; cz++) {
					if (!BlockColumns.wanted(universe, cx, cz, Integer.MAX_VALUE, built)) {
						continue;
					}

					// Round the spot under them, as the game's view distance is (across the ground, however high they are).
					double dx = Math.clamp(mapped.x, cx * 16, cx * 16 + 16) - mapped.x, dz = Math.clamp(mapped.z, cz * 16, cz * 16 + 16) - mapped.z;

					if (dx * dx + dz * dz <= (double) reach * reach) {
						result.add(pack(cx, cz));
					}
				}
			}
		}
	}

	/**
	 * The chunks of every rock of an asteroid cluster that a straight path through it passes close to:
	 * from {@code entry} (relative to the cluster's middle) along {@code direction}.
	 */
	private static void rocksAlong(OrbitingPlot plot, Vector3d entry, Vector3d direction, LongSet result) {
		if (plot.kind() != OrbitingPlot.Kind.ASTEROIDS) {
			return;
		}

		Vector3d way = direction.normalize(new Vector3d()), toRock = new Vector3d(), aside = new Vector3d();
		FaceTransform middle = plot.transform();

		for (AsteroidField.Rock rock : AsteroidField.of(plot).rocks()) {
			toRock.set(rock.x(), rock.y(), rock.z()).sub(entry);
			double along = toRock.dot(way), bound = rock.bound();

			if (along < -bound || toRock.fma(-along, way, aside).length() > bound + 8) {
				continue;
			}

			int minCx = Math.floorDiv((int) Math.floor(middle.originX() + rock.x() - bound), 16), maxCx = Math.floorDiv((int) Math.floor(middle.originX() + rock.x() + bound), 16);
			int minCz = Math.floorDiv((int) Math.floor(middle.originZ() + rock.z() - bound), 16), maxCz = Math.floorDiv((int) Math.floor(middle.originZ() + rock.z() + bound), 16);

			for (int cx = minCx; cx <= maxCx; cx++) {
				for (int cz = minCz; cz <= maxCz; cz++) {
					result.add(pack(cx, cz));
				}
			}
		}
	}

	/** Every so many blocks along a path down through a ceiling, its chunks are sent. */
	private static final double LANDING_STEP = 12;

	/**
	 * From a point under or at a body's ceiling ({@code start}, in the body's own axes), on along
	 * {@code direction} for at most {@code length} blocks: the chunks of the face maps below the last
	 * stretch before the path reaches the ground (the tallest ground can be), and round where it
	 * reaches it. Nothing if it does not come down that low (passing by, or going up).
	 */
	private static void landing(BodySpec body, Vector3d start, Vector3d direction, double length, LongSet result) {
		double ground = body.halfWidth() + PlanetTerrain.of(body).maxRise() + 2;
		Vector3d at = new Vector3d();
		List<Vector3d> stretch = new ArrayList<>();

		for (double s = 0; s <= Math.min(length, 2 * body.ceilingRadius()); s += LANDING_STEP) {
			start.fma(s, direction, at);
			stretch.add(new Vector3d(at));

			if (CubeFace.height(at.x, at.y, at.z) <= ground) {
				// The last few points before the ground, and a wider patch where it reaches it.
				for (int i = Math.max(0, stretch.size() - 4); i < stretch.size(); i++) {
					addAround(body, stretch.get(i), i == stretch.size() - 1 ? 2 : 1, result);
				}

				return;
			}

			// Out through the ceiling: it only skims past, or is going up.
			if (s > 0 && at.length() > body.ceilingRadius()) {
				return;
			}
		}
	}

	/**
	 * The chunks within {@code radius} chunks of the column of the face map that holds a body point;
	 * near an edge, of the neighboring face's map too (the path may come down on either side).
	 */
	private static void addAround(BodySpec body, Vector3d inBody, int radius, LongSet result) {
		double margin = 16 * (radius + 1), highest = CubeFace.height(inBody.x, inBody.y, inBody.z);
		Vector3d plot = new Vector3d();

		for (CubeFace face : CubeFace.ALL) {
			if (inBody.get(face.axis()) * face.sign() < highest - margin) {
				continue;
			}

			body.faceTransform(face).bodyToPlot(inBody, plot);
			int cx = Math.floorDiv((int) Math.floor(plot.x), 16), cz = Math.floorDiv((int) Math.floor(plot.z), 16);

			for (int dx = -radius; dx <= radius; dx++) {
				for (int dz = -radius; dz <= radius; dz++) {
					result.add(pack(cx + dx, cz + dz));
				}
			}
		}
	}
}
