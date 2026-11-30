package dev.outercraft.tracking;

import java.util.ArrayList;
import java.util.List;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.joml.Vector3d;

import dev.outercraft.handoff.Handoff;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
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
			}

			return result;
		}

		int reach = radiusChunks * 16;
		int r = body.halfWidth(), overhang = overhang(body);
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
		for (CubeFace face : CubeFace.values()) {
			if (face == here) {
				continue;
			}

			FaceTransform to = body.faceTransform(face);
			to.bodyToPlot(inBody, mapped);
			double ly = mapped.y - to.originY();

			// A face owns the cells at least as far out along its axis as along either other axis: a
			// pyramid from the center out. Deep down, as near the core, every face's pyramid is close, but
			// none of their surfaces; how far the player is from the pyramid is what counts.
			if (ly < -reach) {
				continue;
			}

			int minCx = Math.floorDiv((int) Math.floor(mapped.x) - reach, 16), maxCx = Math.floorDiv((int) Math.floor(mapped.x) + reach, 16);
			int minCz = Math.floorDiv((int) Math.floor(mapped.z) - reach, 16), maxCz = Math.floorDiv((int) Math.floor(mapped.z) + reach, 16);

			for (int cx = minCx; cx <= maxCx; cx++) {
				for (int cz = minCz; cz <= maxCz; cz++) {
					// Keep chunks that overlap the face's square of ground, plus a margin: above ground a face's
					// territory leans outward past its edges, so hills near an edge and things built there
					// overhang the square.
					int cLx = cx * 16 - to.originX(), cLz = cz * 16 - to.originZ();

					if (cLx < r + overhang && cLx + 16 > -r - overhang && cLz < r + overhang && cLz + 16 > -r - overhang
							&& nearestOwned(mapped.x - to.originX(), ly, mapped.z - to.originZ(), cLx, cLz) <= reach) {
						result.add(pack(cx, cz));
					}
				}
			}
		}

		return result;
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

		for (CubeFace face : CubeFace.values()) {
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
