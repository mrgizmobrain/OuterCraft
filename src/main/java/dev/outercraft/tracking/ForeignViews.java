package dev.outercraft.tracking;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.joml.Vector3d;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;

/**
 * Works out which chunks of <em>other</em> faces a player should receive.
 *
 * <p>A player standing near a cube edge can see the neighboring face, but that face's blocks live
 * in a different plot thousands of blocks away, far outside the normal view distance. This finds the
 * chunks of those plots that are physically close to the player, so the server can send them too.
 */
public final class ForeignViews {
	/** Largest radius, in chunks, of another face's terrain sent as real chunks. */
	public static final int MAX_RADIUS_CHUNKS = 8;

	/** How far past a face's edge, in blocks, chunks are still sent (room for things built overhanging the edge). */
	public static final int OVERHANG = 32;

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
		LongSet result = new LongOpenHashSet();
		int blockX = (int) Math.floor(x), blockZ = (int) Math.floor(z);
		BodySpec body = universe.bodyAt(blockX, blockZ);

		if (body == null) {
			BodySpec around = universe.spaceBodyAt(blockX, blockZ);

			if (around != null) {
				approachingPlots(universe, around, x, y, z, Math.min(radiusChunks, MAX_RADIUS_CHUNKS), t, result);
			}

			return result;
		}

		int radius = Math.min(radiusChunks, MAX_RADIUS_CHUNKS);
		int reach = radius * 16;
		int r = body.halfWidth();
		CubeFace here = PlotLayout.faceAt(blockX);
		FaceTransform from = body.faceTransform(here);
		Vector3d inBody = from.plotToBody(new Vector3d(x, y, z), new Vector3d());
		Vector3d mapped = new Vector3d();

		// The far side of the body is included too when it is close enough, which only happens on small
		// moons: then the whole body is loaded, and walking onto another face needs nothing new.
		for (CubeFace face : CubeFace.values()) {
			if (face == here) {
				continue;
			}

			FaceTransform to = body.faceTransform(face);
			to.bodyToPlot(inBody, mapped);
			double lx = mapped.x - to.originX(), ly = mapped.y - to.originY(), lz = mapped.z - to.originZ();

			// How far the player is from that face's surface plane; far away means nothing of it is near.
			if (Math.abs(ly - r) > reach) {
				continue;
			}

			int minCx = Math.floorDiv((int) Math.floor(mapped.x) - reach, 16), maxCx = Math.floorDiv((int) Math.floor(mapped.x) + reach, 16);
			int minCz = Math.floorDiv((int) Math.floor(mapped.z) - reach, 16), maxCz = Math.floorDiv((int) Math.floor(mapped.z) + reach, 16);

			for (int cx = minCx; cx <= maxCx; cx++) {
				for (int cz = minCz; cz <= maxCz; cz++) {
					// Keep chunks that overlap the face's square of ground, plus a margin: above ground a face's
					// territory leans outward past its edges, so things built near an edge overhang the square.
					int cLx = cx * 16 - to.originX(), cLz = cz * 16 - to.originZ();

					if (cLx < r + OVERHANG && cLx + 16 > -r - OVERHANG && cLz < r + OVERHANG && cLz + 16 > -r - OVERHANG) {
						result.add(pack(cx, cz));
					}
				}
			}
		}

		return result;
	}

	/**
	 * For a player in a body's space within {@link #PLOT_PRELOAD} of an orbiting plot's reach: the
	 * plot's chunks around where they would come in (the point of its reach nearest them), as far as
	 * it has blocks.
	 */
	private static void approachingPlots(Universe universe, BodySpec body, double x, double y, double z, int radiusChunks, double t, LongSet result) {
		Vector3d player = body.spaceTransform().plotToBody(new Vector3d(x, y, z), new Vector3d());
		Vector3d fromMiddle = new Vector3d();

		for (OrbitingPlot plot : universe.plotsAround(body)) {
			player.sub(plot.offset(body, t, fromMiddle), fromMiddle);
			double distance = fromMiddle.length();

			if (distance > plot.reach() + PLOT_PRELOAD) {
				continue;
			}

			if (distance > plot.reach()) {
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
}
