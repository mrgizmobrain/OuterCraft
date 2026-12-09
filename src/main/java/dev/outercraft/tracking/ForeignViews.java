package dev.outercraft.tracking;

import java.util.ArrayList;
import java.util.List;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.joml.Vector3d;

import dev.outercraft.handoff.Handoff;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlotLayout;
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

	/** How far past where a face's ground can reach over its edge, in blocks, chunks are still sent (room for things built overhanging it). */
	public static final int OVERHANG = 32;

	/** How far past a face's edge, in blocks, its chunks are sent: as far as a hill can reach over the edge, plus {@link #OVERHANG}. */
	public static int overhang(BodySpec body) {
		return PlanetTerrain.of(body).maxRise() + OVERHANG;
	}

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
		LongSet result = new LongOpenHashSet();
		int blockX = (int) Math.floor(x), blockZ = (int) Math.floor(z);
		BodySpec body = universe.bodyAt(blockX, blockZ);

		if (body == null) {
			BodySpec around = universe.spaceBodyAt(blockX, blockZ);

			if (around != null) {
				Vector3d velocity = new Vector3d(vx, vy, vz);
				approachingPlots(universe, around, x, y, z, velocity, Math.min(radiusChunks, MAX_RADIUS_CHUNKS), t, result);
				approachingGround(universe, around, x, y, z, velocity, t, result);
				groundBelow(around, x, y, z, radiusChunks, t, result);
			}

			return result;
		}

		int reach = radiusChunks * 16;
		// The box of sections the game draws round the player: chunks as far as the view distance and one more
		// (its grace, see ChunkTrackingView.isInViewDistance), and as many sections above and below the player's.
		int across = (radiusChunks + 1) * 16, upDown = (radiusChunks + 1) * 16;
		int r = body.halfWidth(), overhang = overhang(body);
		PlanetTerrain terrain = PlanetTerrain.of(body);
		CubeFace here = PlotLayout.faceAt(blockX);
		FaceTransform from = body.faceTransform(here);
		Vector3d inBody = from.plotToBody(new Vector3d(x, y, z), new Vector3d());
		Vector3d mapped = new Vector3d();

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

			// A face owns the cells at least as far out along its axis as along either other axis: a
			// pyramid from the center out. Deep down, as near the core, every face's pyramid is close, but
			// none of their surfaces; how far the player is from the pyramid is what counts.
			if (ly < -Math.max(reach, upDown)) {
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
			// seen only along sight lines over the player's own face's ground there (see deepestSeen).
			EdgeProfile edge = towardHere < 0 ? null : new EdgeProfile(terrain, here, face, towardHere, inBody, across);
			double above = towardHere < 0 ? 0 : towardSign * (towardHere == 0 ? lx : lz) - r;
			int minCx = Math.floorDiv((int) Math.floor(mapped.x - Math.max(reach, box[0])), 16), maxCx = Math.floorDiv((int) Math.floor(mapped.x + Math.max(reach, box[0])), 16);
			int minCz = Math.floorDiv((int) Math.floor(mapped.z - Math.max(reach, box[2])), 16), maxCz = Math.floorDiv((int) Math.floor(mapped.z + Math.max(reach, box[2])), 16);

			for (int cx = minCx; cx <= maxCx; cx++) {
				for (int cz = minCz; cz <= maxCz; cz++) {
					// Keep chunks that overlap the face's square of ground, plus a margin: above ground a face's
					// territory leans outward past its edges, so hills near an edge and things built there
					// overhang the square.
					int cLx = cx * 16 - to.originX(), cLz = cz * 16 - to.originZ();

					if (cLx >= r + overhang || cLx + 16 <= -r - overhang || cLz >= r + overhang || cLz + 16 <= -r - overhang) {
						continue;
					}

					// Within reach of the player; or in the box the game draws, and seen there: a column's cells
					// under its ground are hidden in it (round the player, in a cave, they are within reach).
					if (nearestOwned(lx, ly, lz, cLx, cLz) <= reach) {
						result.add(pack(cx, cz));
					} else if (ly - box[1] <= r + terrain.maxRise() + overhang
							&& ownsInBox(lx, ly, lz, box, cLx, cLz, towardHere, towardSign, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
						double lowest = edge == null ? Double.NEGATIVE_INFINITY : r - deepestSeen(r - ly, above, edge.depthToward(cLx, cLz) + 2, 16);

						if (ownsInBox(lx, ly, lz, box, cLx, cLz, towardHere, towardSign, lowest, r - 1 + lowestGround(terrain, face, cx, cz, cLx, cLz))) {
							result.add(pack(cx, cz));
						}
					}
				}
			}
		}

		return result;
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
	 * How deep below the nominal surface the ground of the player's face goes just inside its edge with a
	 * neighboring face, chunk by chunk along the edge: sight lines from the player over that edge pass above it.
	 */
	private static final class EdgeProfile {
		private final int[] depth;
		private final int first, player, origin;
		private final boolean alongZ;
		/** Which of the neighbor's own sideways axes runs along the edge, and whether the same way as the player's face's. */
		private final int otherAxis, otherSign;

		EdgeProfile(PlanetTerrain terrain, CubeFace here, CubeFace other, int towardHere, Vector3d inBody, int reach) {
			int r = terrain.body().halfWidth();
			FaceTransform map = terrain.body().faceTransform(here);
			Rot90 toLocal = here.bodyToLocal(), toBody = other.localToBody();
			// The neighbor's up, in this face's axes: which way the edge is.
			double ux = toLocal.applyX(toBody.applyX(0, 1, 0), toBody.applyY(0, 1, 0), toBody.applyZ(0, 1, 0));
			double uz = toLocal.applyZ(toBody.applyX(0, 1, 0), toBody.applyY(0, 1, 0), toBody.applyZ(0, 1, 0));
			alongZ = Math.abs(ux) > 0.5;
			int side = (int) Math.signum(alongZ ? ux : uz);
			otherAxis = 2 - towardHere;
			double ox = otherAxis == 0 ? 1 : 0, oz = otherAxis == 2 ? 1 : 0;
			double otherHere = alongZ ? toLocal.applyZ(toBody.applyX(ox, 0, oz), toBody.applyY(ox, 0, oz), toBody.applyZ(ox, 0, oz))
					: toLocal.applyX(toBody.applyX(ox, 0, oz), toBody.applyY(ox, 0, oz), toBody.applyZ(ox, 0, oz));
			otherSign = otherHere > 0 ? 1 : -1;
			origin = alongZ ? map.originZ() : map.originX();
			Vector3d local = toLocal.apply(inBody, new Vector3d());
			double at = alongZ ? local.z : local.x;
			player = Math.floorDiv(origin + (int) Math.floor(at), 16);
			first = Math.floorDiv(origin + (int) Math.floor(at) - reach, 16);
			depth = new int[Math.floorDiv(origin + (int) Math.floor(at) + reach, 16) - first + 1];

			for (int i = 0; i < depth.length; i++) {
				int start = (first + i) * 16 - origin;

				if (start + 16 <= -r || start >= r) {
					continue;
				}

				int inside = side * (r - 8), chunkAcross = Math.floorDiv((alongZ ? map.originX() : map.originZ()) + inside, 16);
				int cx = alongZ ? chunkAcross : first + i, cz = alongZ ? first + i : chunkAcross;
				depth[i] = Math.max(0, -lowestGround(terrain, here, cx, cz, cx * 16 - map.originX(), cz * 16 - map.originZ()));
			}
		}

		/**
		 * The deepest of it between the player and a chunk column of the neighbor (starting at (cLx, cLz) of its
		 * own space): the stretch of the edge sight lines from the one to the other cross.
		 */
		int depthToward(int cLx, int cLz) {
			int from = otherAxis == 0 ? cLx : cLz;
			// Along the edge, in the player's face's space: the column's span, as plot chunks.
			int a = otherSign > 0 ? from : -(from + 16), b = a + 15;
			int lo = Math.min(player, Math.floorDiv(origin + a, 16)) - first, hi = Math.max(player, Math.floorDiv(origin + b, 16)) - first;
			int most = 0;

			for (int i = Math.max(0, lo); i <= Math.min(depth.length - 1, hi); i++) {
				most = Math.max(most, depth[i]);
			}

			return most;
		}
	}

	/** Each body's columns' lowest ground (see {@link #lowestGround}), by chunk position, as the seed has it. */
	private static final java.util.Map<PlanetTerrain, it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap> LOWEST_GROUND = new java.util.WeakHashMap<>();

	/**
	 * The lowest top of a chunk column's ground, in blocks from the face's nominal surface, as the seed has it
	 * (at its corners and middle, less a few blocks for what lies between): its cells below are buried.
	 * Where it holds no ground of its own (past the face's edge), its sea's level, or the nominal surface.
	 */
	static int lowestGround(PlanetTerrain terrain, CubeFace face, int cx, int cz, int cLx, int cLz) {
		it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap known;

		synchronized (LOWEST_GROUND) {
			known = LOWEST_GROUND.computeIfAbsent(terrain, t -> new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap());
		}

		long key = pack(cx, cz);

		synchronized (known) {
			if (known.containsKey(key)) {
				return known.get(key);
			}
		}

		int lowest = Integer.MAX_VALUE;

		for (int[] spot : new int[][] {{0, 0}, {15, 0}, {0, 15}, {15, 15}, {8, 8}}) {
			int ground = terrain.groundOffset(face, cLx + spot[0], cLz + spot[1]);

			if (ground != PlanetTerrain.NO_GROUND) {
				lowest = Math.min(lowest, ground);
			}
		}

		lowest = lowest == Integer.MAX_VALUE ? (terrain.hasSeas() ? PlanetTerrain.SEA_LEVEL_OFFSET : 0) : lowest - 6;

		synchronized (known) {
			known.put(key, lowest);
		}

		return lowest;
	}

	/**
	 * How far below the edge the player shares with a neighboring face that face's cells can be seen from
	 * where the player is: past a ground that is at most {@code deepestGround} down, over the edge or down
	 * through a sea, to cells at most {@code highestGround} up from it. {@code away} is how far the player is
	 * from the neighbor's plane, {@code above} how high over the edge. A sight line over the edge's deepest
	 * ground goes on down at the slope it came at; close to the edge (within the ground's depth of it) it
	 * can look straight down along the neighbor, so with no end.
	 */
	static double deepestSeen(double away, double above, double deepestGround, double highestGround) {
		if (away <= deepestGround + 1) {
			return Double.MAX_VALUE;
		}

		double over = Math.max(above, 0);
		return (over + deepestGround) * (highestGround + away) / (away - deepestGround) - over + 4;
	}

	/** Spacing, in blocks, of the points of a chunk column {@link #nearestOwned} tries. */
	private static final int NEAREST_STEP = 2;

	/**
	 * At least how far a point (lx, ly, lz) of a face's local space is from the cells that face owns in
	 * the chunk column starting at (cLx, cLz). A face owns the cells at least as high as they are far out
	 * sideways, so over each spot (x, z) of the column the nearest owned cell is at height
	 * max(ly, |x|, |z|). That distance is tried on a grid of spots {@link #NEAREST_STEP} apart; between
	 * them it changes at most as fast as the spot moves, so taking off one step (and a block for cells
	 * on the edges themselves) never makes it more than it is.
	 */
	static double nearestOwned(double lx, double ly, double lz, int cLx, int cLz) {
		double best = Double.MAX_VALUE;

		for (int i = 0; i <= 16; i += NEAREST_STEP) {
			double x = cLx + i, dx = x - lx;

			for (int k = 0; k <= 16; k += NEAREST_STEP) {
				double z = cLz + k, dz = z - lz;
				double below = Math.max(0, Math.max(Math.abs(x), Math.abs(z)) - ly);
				best = Math.min(best, dx * dx + dz * dz + below * below);
			}
		}

		return Math.max(0, Math.sqrt(best) - NEAREST_STEP - 1);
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
	private static void groundBelow(BodySpec body, double x, double y, double z, int radiusChunks, double t, LongSet result) {
		if (!body.hasSurface() || radiusChunks <= 0) {
			return;
		}

		// Where the player is in the body's own axes, which turn with it: what is under them now.
		Vector3d inBody = body.spin().toBody(body.spaceTransform().plotToBody(new Vector3d(x, y, z), new Vector3d()), t, new Vector3d());

		if (inBody.length() > GROUND_FROM_SPACE * body.ceilingRadius()) {
			return;
		}

		int r = body.halfWidth(), overhang = overhang(body), reach = radiusChunks * 16;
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
					int cLx = cx * 16 - to.originX(), cLz = cz * 16 - to.originZ();

					if (cLx >= r + overhang || cLx + 16 <= -r - overhang || cLz >= r + overhang || cLz + 16 <= -r - overhang) {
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
