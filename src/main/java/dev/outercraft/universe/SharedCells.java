package dev.outercraft.universe;

import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.joml.Vector3d;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.chunk.LevelChunk;

import dev.outercraft.WorldMemory;
import dev.outercraft.debug.Costs;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.math.Rot90;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * Cells exactly on a boundary between two faces (see {@link Seams#shared}) are kept in both faces'
 * maps, so everything the game does by looking at the next block (sneaking to an edge and stopping,
 * snow lying on it, mobs finding their way over it, a torch set against it, leaves counting the way to
 * their log) finds the same block from either side. The owner's map ({@link CubeFace#owner}) has the
 * cell as it really is; the others have copies, turned to their own terms.
 *
 * <p>The owner's cell is the real one; the copies only mirror it. When the owner's cell changes, the
 * new block is copied into the others (on the server); when a copy is changed by anything (a block
 * next to it in its own map, an explosion), it is put back as the owner's. Copies do not tick on their
 * own (no water flowing, sand falling, leaves decaying or crops growing in them; see
 * {@code ServerLevelMixin}), and what players do to one is done to the owner's cell instead
 * ({@code SeamInteraction}). When a chunk is loaded its shared cells are put in step with their owner's,
 * which also brings in what the world's decoration set only in the owner's map (trees, plants, snow).
 * What a block keeps besides its state (a chest's contents) is kept only in the owner's map.
 */
public final class SharedCells {
	/** Chunks whose shared cells are still to be put in step with their other maps, per level. */
	private static final Map<Level, ArrayDeque<ChunkPos>> LOADED = WorldMemory.ofServer(new IdentityHashMap<>());
	/**
	 * Chunks put in step per tick at most, and for no longer than this a tick (at least one is): a chunk takes from
	 * a twentieth of a millisecond to several where its cells must be set, so 64 of them at once, as chunks round a
	 * player arrived, held up ticks by up to a second (measured 2026-12-19).
	 */
	private static final int CHUNKS_PER_TICK = 64;
	private static final long NANOS_PER_TICK = 3_000_000L;
	/** The blocks set to put cells in step, timed (the performance pass, see {@code Costs}). */
	private static final Costs.Meter PUTS = Costs.meter("server", "SharedCells cells set");
	/** Set while copying, so a copy set in place is not copied back. */
	private static final ThreadLocal<Boolean> COPYING = ThreadLocal.withInitial(() -> false);

	private SharedCells() {
	}

	/** A block turned from one map's terms into another's: its facing, its axis. What cannot be turned so (stairs on their side) is left as it is. */
	public static BlockState turned(BlockState state, Rot90 rotation) {
		BlockState out = state;

		for (Property<?> property : state.getProperties()) {
			Object value = state.getValue(property);

			if (value instanceof Direction direction) {
				out = set(out, property, turned(direction, rotation));
			} else if (value instanceof Direction.Axis axis) {
				out = set(out, property, turned(Direction.fromAxisAndDirection(axis, Direction.AxisDirection.POSITIVE), rotation).getAxis());
			}
		}

		return out;
	}

	public static Direction turned(Direction direction, Rot90 rotation) {
		Vector3d v = rotation.apply(new Vector3d(direction.getStepX(), direction.getStepY(), direction.getStepZ()), new Vector3d());
		return Direction.getApproximateNearest(v.x, v.y, v.z);
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static BlockState set(BlockState state, Property property, Object value) {
		return property.getPossibleValues().contains(value) ? state.setValue(property, (Comparable) value) : state;
	}

	/**
	 * After a block is set (see {@code LevelMixin}): if it is an owner's cell on a boundary, the new block
	 * copied into the other maps that keep it; if it is a copy, put back as its owner's.
	 */
	public static void changed(Level level, BlockPos pos) {
		if (!(level instanceof ServerLevel server) || COPYING.get() || !UniverseDimension.is(level)) {
			return;
		}

		List<Seams.Copy> copies = Seams.copiesOf(pos.getX(), pos.getY(), pos.getZ());

		if (copies.isEmpty()) {
			return;
		}

		COPYING.set(true);

		try {
			if (copies.getFirst().owner()) {
				BlockPos owner = copies.getFirst().pos();

				if (isLoaded(server, owner.getX(), owner.getZ())) {
					mirror(server, owner, pos);
				}

				return;
			}

			BlockState state = level.getBlockState(pos);

			for (Seams.Copy copy : copies) {
				// (A chunk not loaded has it put in step when it is, see inStep. Loaded for it, as it was until 2026-12-23,
				// kelp growing at the rim of what is loaded held up a tick by 60 milliseconds.)
				if (isLoaded(server, copy.pos().getX(), copy.pos().getZ())) {
					put(server, copy.pos(), turned(state, copy.rotation()), false, isLoadedAround(server, copy.pos()) ? Block.UPDATE_ALL : Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
				}
			}
		} finally {
			COPYING.set(false);
		}
	}

	/** A copy put back as its owner's cell is (turned to the copy's map). */
	private static void mirror(ServerLevel level, BlockPos owner, BlockPos copy) {
		for (Seams.Copy other : Seams.copiesOf(owner.getX(), owner.getY(), owner.getZ())) {
			if (other.pos().equals(copy)) {
				put(level, copy, turned(level.getBlockState(owner), other.rotation()), false, isLoadedAround(level, copy) ? Block.UPDATE_CLIENTS : Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
			}
		}
	}

	private static boolean isLoaded(ServerLevel level, int x, int z) {
		return level.getChunkSource().getChunkNow(x >> 4, z >> 4) != null;
	}

	/** Whether the blocks beside a cell are all in loaded chunks: telling one that is not of a change makes the server load it there and then. */
	private static boolean isLoadedAround(ServerLevel level, BlockPos pos) {
		return isLoaded(level, pos.getX() - 1, pos.getZ()) && isLoaded(level, pos.getX() + 1, pos.getZ())
				&& isLoaded(level, pos.getX(), pos.getZ() - 1) && isLoaded(level, pos.getX(), pos.getZ() + 1);
	}

	private static void put(ServerLevel level, BlockPos pos, BlockState state, boolean owner, int flags) {
		if (!level.getBlockState(pos).equals(state)) {
			long start = PUTS.start();
			level.setBlock(pos, state, flags);
			PUTS.stop(start);
		}

		if (!owner && level.getBlockEntity(pos) != null) {
			level.removeBlockEntity(pos);
		}
	}

	/** A chunk loaded in the universe dimension: its shared cells to be put in step soon. */
	public static void loaded(ServerLevel level, LevelChunk chunk) {
		if (UniverseDimension.is(level) && UniverseDimension.universe(level).bodyAt(chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ()) != null) {
			LOADED.computeIfAbsent(level, l -> new ArrayDeque<>()).add(chunk.getPos());
		}
	}

	/** Each tick, some loaded chunks' shared cells put in step with the other maps that hold them. */
	public static void tick(MinecraftServer server) {
		long until = System.nanoTime() + NANOS_PER_TICK;

		for (ServerLevel level : server.getAllLevels()) {
			ArrayDeque<ChunkPos> queue = LOADED.get(level);

			for (int i = 0; queue != null && i < CHUNKS_PER_TICK && !queue.isEmpty() && (i == 0 || System.nanoTime() < until); i++) {
				ChunkPos chunk = queue.poll();

				if (level.getChunkSource().getChunkNow(chunk.x(), chunk.z()) != null) {
					Universe.within(UniverseDimension.universe(level), () -> {
						inStep(level, chunk);
						return null;
					});
				}
			}
		}
	}

	/**
	 * A chunk's shared cells put in step: each column's lowest held cell is its one cell on a boundary
	 * ({@link PlanetTerrain#lowestHeld}); the owner's block is copied into the other maps' (all loaded).
	 */
	public static void inStep(ServerLevel level, ChunkPos chunk) {
		BodySpec body = Universe.layout().bodyAt(chunk.getMinBlockX(), chunk.getMinBlockZ());

		if (body == null) {
			return;
		}

		FaceTransform map = body.faceTransform(body.geometry().faceAt(chunk.getMinBlockX()));
		COPYING.set(true);

		try {
			for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
				for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
					int ly = PlanetTerrain.lowestHeld(x - map.originX(), z - map.originZ());
					int y = map.originY() + ly;

					if (y < level.getMinY() || y >= level.getMaxY() || ly >= body.ceilingRadius()) {
						continue;
					}

					List<Seams.Copy> copies = Seams.copiesOf(x, y, z);

					if (copies.isEmpty()) {
						continue;
					}

					// From the owner's map: this one, or the first copy's.
					BlockPos owner = copies.getFirst().owner() ? copies.getFirst().pos() : new BlockPos(x, y, z);

					if (!isLoaded(level, owner.getX(), owner.getZ())) {
						continue;
					}

					BlockState state = level.getBlockState(owner);

					for (Seams.Copy copy : Seams.copiesOf(owner.getX(), owner.getY(), owner.getZ())) {
						if (isLoaded(level, copy.pos().getX(), copy.pos().getZ())) {
							// Its shape already known (a copy of its owner's): the game would otherwise update its
							// neighbors' shapes, and the one past the seam is in a chunk not loaded, which the server
							// then loads (or makes) there and then, holding up its tick by up to tens of
							// milliseconds a cell (the performance pass, 2026-12-19: 145 ms a second on a new world).
							put(level, copy.pos(), turned(state, copy.rotation()), false, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
						}
					}
				}
			}
		} finally {
			COPYING.set(false);
		}
	}

	/** For tests: how many loaded chunks' shared cells are still to be put in step. */
	public static int waiting() {
		return LOADED.values().stream().mapToInt(ArrayDeque::size).sum();
	}
}
