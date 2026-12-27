package dev.outercraft.universe;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.lighting.LightEngine;

import dev.outercraft.math.FaceTransform;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * The light of torches and the like, over an edge between two faces. A cell on the boundary between them is kept in both faces' maps
 * ({@link SharedCells}): light that comes to it in the one map is there in the other too, and goes on from there over that face's ground.
 * Until 2026-12-26 it ended at the edge, which was a line across the ground wherever there was a lamp near one (most of all on a planet
 * drawn as a ball), and monsters came up in the dark right behind it.
 *
 * <p>One of these is for one level's light, on the thread that works it out.
 */
public final class EdgeLight {
	private static final long[] NONE = {};
	private static final Direction[] SIDES = Direction.values(), NO_SIDES = {};

	/** Null for a level without planets. */
	private final @Nullable Level level;
	/** The face's map last asked about: its middle, and twice how far out from there it has cells (less than nothing for no face). */
	private int middleX, middleY, middleZ, reach = -1;
	/** The chunk that was looked up for it. */
	private int chunkX = Integer.MIN_VALUE, chunkZ;

	private EdgeLight(@Nullable Level level) {
		this.level = level;
	}

	public static EdgeLight of(BlockGetter level) {
		return new EdgeLight(level instanceof Level real && UniverseDimension.is(real) ? real : null);
	}

	/** The same cell in the other faces' maps that keep it, for one on a boundary; none for any other. (Asked for every cell that light goes through.) */
	public long[] copiesOf(long cell) {
		if (level == null) {
			return NONE;
		}

		int x = BlockPos.getX(cell), y = BlockPos.getY(cell), z = BlockPos.getZ(cell);

		if (outward(x, z) > reach && (x >> 4 != chunkX || z >> 4 != chunkZ)) {
			look(x, z);
		}

		// (On a boundary a cell's middle is as far out to a side as it is up; here in half blocks.)
		int out = outward(x, z);

		if (out > reach || out != 2 * (y - middleY) + 1) {
			return NONE;
		}

		return Universe.within(UniverseDimension.of(level), () -> Seams.copiesOf(x, y, z).stream().mapToLong(copy -> copy.pos().asLong()).toArray());
	}

	/** How far out to a side a column's middle is from that of the map, in half blocks. */
	private int outward(int x, int z) {
		return Math.max(Math.abs(2 * (x - middleX) + 1), Math.abs(2 * (z - middleZ) + 1));
	}

	private void look(int x, int z) {
		chunkX = x >> 4;
		chunkZ = z >> 4;
		BodySpec body = Universe.within(UniverseDimension.of(level), () -> Universe.layout().bodyAt(x, z));
		reach = -1;

		if (body != null) {
			FaceTransform map = body.faceTransform(body.geometry().faceAt(x));
			middleX = map.originX();
			middleY = map.originY();
			middleZ = map.originZ();
			reach = (int) (2 * body.ceilingRadius());
		}
	}

	/**
	 * A chunk has come, with its light as it was saved or sent. Light at its cells on a boundary goes on in the other maps that keep them, and
	 * light that is there comes into it; and light goes on from cells on a boundary, in it and beside it, to those next to them that are darker than that
	 * makes them. (Nothing else would have any of them looked at again. The two chunks beside an edge are sent one after the other, and the one may
	 * be lit from over the edge only after it was sent.)
	 */
	public static void arrived(Level level, LevelChunk chunk) {
		ChunkPos pos = chunk.getPos();
		BodySpec body = Universe.layout().bodyAt(pos.getMinBlockX(), pos.getMinBlockZ());

		if (body == null) {
			return;
		}

		FaceTransform map = body.faceTransform(body.geometry().faceAt(pos.getMinBlockX()));
		BlockPos.MutableBlockPos cell = new BlockPos.MutableBlockPos(), next = new BlockPos.MutableBlockPos();

		for (int x = pos.getMinBlockX() - 1; x <= pos.getMaxBlockX() + 1; x++) {
			for (int z = pos.getMinBlockZ() - 1; z <= pos.getMaxBlockZ() + 1; z++) {
				int up = PlanetTerrain.lowestHeld(x - map.originX(), z - map.originZ());
				cell.set(x, map.originY() + up, z);

				// (Under the middle of a side they are deep in solid ground, where there is no light.)
				if (up >= body.ceilingRadius() || level.isOutsideBuildHeight(cell) || !letsLightThrough(level, cell)) {
					continue;
				}

				int here = level.getBrightness(LightLayer.BLOCK, cell);

				if (pos.contains(cell)) {
					for (Seams.Copy copy : Seams.copiesOf(x, cell.getY(), z)) {
						int there = level.getBrightness(LightLayer.BLOCK, copy.pos());

						if (here != there) {
							level.getLightEngine().checkBlock(here > there ? copy.pos() : cell);
						}
					}
				}

				for (Direction side : here > 2 ? SIDES : NO_SIDES) {
					next.setWithOffset(cell, side);

					if (level.getBrightness(LightLayer.BLOCK, next) < here - 1 && letsLightThrough(level, next)) {
						level.getLightEngine().checkBlock(next);
					}
				}
			}
		}
	}

	/** Whether light gets into a cell; not into one that is not there now. */
	private static boolean letsLightThrough(Level level, BlockPos cell) {
		ChunkAccess chunk = level.getChunkSource().getChunkNow(cell.getX() >> 4, cell.getZ() >> 4);
		return chunk != null && chunk.getBlockState(cell).getLightDampening() < LightEngine.MAX_LEVEL;
	}
}
