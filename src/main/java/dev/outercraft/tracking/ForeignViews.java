package dev.outercraft.tracking;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.joml.Vector3d;

import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.PlotLayout;
import dev.outercraft.universe.Universe;

/**
 * Works out which chunks of <em>other</em> faces a player should receive.
 *
 * <p>A player standing near a cube edge can see the neighbouring face, but that face's blocks live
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
	 * @param x player position in world (plot) coordinates
	 * @param radiusChunks how far around the player to include, in chunks
	 * @return packed positions of the chunks of other faces of the same body that are within range
	 */
	public static LongSet compute(Universe universe, double x, double y, double z, int radiusChunks) {
		LongSet result = new LongOpenHashSet();
		int blockX = (int) Math.floor(x), blockZ = (int) Math.floor(z);
		BodySpec body = universe.bodyAt(blockX, blockZ);

		if (body == null) {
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
}
