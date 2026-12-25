package dev.outercraft.tracking;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.LongPredicate;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import dev.outercraft.WorldMemory;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.OrbitingPlot;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Which chunk columns of the universe are worth having: loaded, sent and kept.
 *
 * <p>A face's map is a pyramid from its body's center up, so past the face's edge its cells begin as high up as the column
 * is far out: there is something there only where a hill, a tree or a building near the edge leans out over it. Until
 * 2026-12-23 every chunk within view was made, lit, saved, sent and kept, there or not, as far out as the highest hill of the
 * body could have reached: with a view of 32 chunks 11,500 of them on a body 384 blocks across, whose ground is 3,456, and most of
 * them all over again at every edge crossed.
 *
 * <p>So: the chunks of a face's square and the ring round it always; and past it, those found to hold blocks, and the ring
 * round them (what has blocks has its neighbors, which drawing and lighting it wait for). The game loads two chunks more round
 * every one it is asked for, so what leans out is found chunk by chunk, however far it goes, seed's or built. What stands
 * quite apart out there is found once somebody comes near.
 */
public final class BlockColumns {
	/** Within this many chunks of a player every chunk is there, blocks or none, so that what flies, falls or is thrown there goes on. */
	public static final int NEAR = 6;

	/** Chunks past a face's edge found to hold blocks, and those with the ring round each. */
	private record Found(LongOpenHashSet holding, LongOpenHashSet withRings) {
	}

	/** By level. Only on the server's thread. */
	private static final Map<Level, Found> FOUND = WorldMemory.ofServer(new IdentityHashMap<>());
	private static int version;

	private BlockColumns() {
	}

	/** Whether a chunk this many chunks from a player (the farther of the two ways across) is worth having, whatever has been found: near them, a face's own, an orbiting plot's. */
	public static boolean always(Universe universe, int chunkX, int chunkZ, int away) {
		if (away <= NEAR) {
			return true;
		}

		int x = chunkX * 16, z = chunkZ * 16;
		// (Plots are whole numbers of chunks, so a chunk's middle tells whose it is.)
		BodySpec body = universe.bodyAt(x + 8, z + 8);

		if (body != null) {
			FaceTransform map = body.faceTransform(body.geometry().faceAt(x + 8));
			return pastEdge(body.halfWidth(), x - map.originX(), z - map.originZ()) < 16;
		}

		OrbitingPlot plot = universe.plotAt(x + 8, z + 8);

		if (plot == null) {
			return false;
		}

		// (Where it can have blocks, and the ring round that.)
		FaceTransform middle = plot.transform();
		double nx = Math.max(0, Math.max(x - 16 - middle.originX(), middle.originX() - x - 32)), nz = Math.max(0, Math.max(z - 16 - middle.originZ(), middle.originZ() - z - 32));
		return nx * nx + nz * nz < (double) plot.buildRadius() * plot.buildRadius();
	}

	/** {@link #always}, or found to hold blocks or beside one that was ({@link #built}). */
	public static boolean wanted(Universe universe, int chunkX, int chunkZ, int away, LongPredicate built) {
		return always(universe, chunkX, chunkZ, away) || built.test(ForeignViews.pack(chunkX, chunkZ));
	}

	/** Adds a chunk and the ring round it to some chunks (packed). */
	static void addWithRing(int chunkX, int chunkZ, LongSet to) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				to.add(ForeignViews.pack(chunkX + dx, chunkZ + dz));
			}
		}
	}

	/** How far past a face's edge the chunk starting at (cLx, cLz) of its space is, in blocks: under 0 if any of it is within the edge. */
	static int pastEdge(int halfWidth, int cLx, int cLz) {
		return Math.max(Math.max(cLx, -(cLx + 16)), Math.max(cLz, -(cLz + 16))) - halfWidth;
	}

	/** The chunks past a face's edge found to hold blocks in a level so far, and those beside them. */
	public static LongPredicate built(ServerLevel level) {
		Found found = FOUND.get(level);
		return found == null ? chunk -> false : found.withRings::contains;
	}

	/** Changes whenever another chunk past an edge has been found to hold blocks. */
	public static int version() {
		return version;
	}

	/** A chunk has been loaded: noted, if it is past a face's edge and has blocks. */
	public static void loaded(ServerLevel level, LevelChunk chunk) {
		if (!UniverseDimension.is(level) || !isPastEdge(level, chunk.getPos().x(), chunk.getPos().z())) {
			return;
		}

		for (LevelChunkSection section : chunk.getSections()) {
			if (!section.hasOnlyAir()) {
				found(level, chunk.getPos().pack());
				return;
			}
		}
	}

	/** A block has been set. */
	public static void changed(Level level, BlockPos pos, BlockState state) {
		if (state.isAir() || !(level instanceof ServerLevel server) || !UniverseDimension.is(level)) {
			return;
		}

		int chunkX = pos.getX() >> 4, chunkZ = pos.getZ() >> 4;

		if (isPastEdge(server, chunkX, chunkZ)) {
			found(server, ChunkPos.pack(chunkX, chunkZ));
		}
	}

	private static boolean isPastEdge(ServerLevel level, int chunkX, int chunkZ) {
		int x = chunkX * 16, z = chunkZ * 16;
		BodySpec body = UniverseDimension.universe(level).bodyAt(x + 8, z + 8);

		if (body == null) {
			return false;
		}

		FaceTransform map = body.faceTransform(body.geometry().faceAt(x + 8));
		return pastEdge(body.halfWidth(), x - map.originX(), z - map.originZ()) >= 0;
	}

	private static void found(ServerLevel level, long chunk) {
		Found found = FOUND.computeIfAbsent(level, l -> new Found(new LongOpenHashSet(), new LongOpenHashSet()));

		if (found.holding.add(chunk)) {
			addWithRing(ChunkPos.getX(chunk), ChunkPos.getZ(chunk), found.withRings);
			version++;
		}
	}
}
