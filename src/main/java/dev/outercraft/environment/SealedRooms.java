package dev.outercraft.environment;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;
import dev.outercraft.block.BurntOut;
import dev.outercraft.text.Words;
import dev.outercraft.universe.PlanetType.Air;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.ThereNow;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Sealed rooms (see {@link RoomFinder}) on the server: a closed room keeps the vacuum or thin air out,
 * and the plants in it make its air, as terraforming does for a whole world but with far fewer plants.
 *
 * <p>Rooms are found round players wherever the world's own air is not breathable, every
 * {@link #EVERY} ticks. A room found already closed (one built before, or come upon) has all the air its
 * plants make; one just closed by a wall set in place starts empty, and its plants fill it over
 * {@link #REFILL_TICKS}. A room is worked out again whenever a block in it or in its walls changes: if
 * it is still sealed it keeps its air (thinned if it got bigger); if not, its air leaks out over a
 * fortieth of a second for each of its blocks of air (see {@link RoomFinder#leakPerTick}), puffs of it
 * seen rushing toward the break and pulling what is loose in it out ({@link RoomPull}), and once it is too thin to breathe the torches, lanterns and fires in
 * it go out if the world outside has no air; closed again in time, it keeps what is left. While a room
 * fills, puffs rise from its plants. A room never has worse air than the world outside it. Rooms are
 * kept only near players and are not saved.
 *
 * <p>Clients are told the air round their player ({@link RoomAirPayload}), as {@link #clientAir}.
 */
public final class SealedRooms {
	/** Blocks that make air in a room: living plants. */
	public static final TagKey<Block> MAKES_AIR = TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath(OuterCraft.MOD_ID, "makes_air"));
	/** Ticks between looks for rooms round players (and the step their air fills by). */
	public static final int EVERY = 10;
	/** A room's plants fill it from empty to all the air they make in this long. */
	public static final int REFILL_TICKS = 1200;
	/** A wall set this recently (ticks) means a room it closes was just closed, so starts empty. */
	private static final int RECENT = REFILL_TICKS;
	/** Ticks between puffs of air seen moving in rooms, and how near a player must be to them. */
	private static final int PUFF_EVERY = 2, PUFFS_SEEN = 48;
	/** Rooms with no player this near are forgotten. */
	private static final int KEEP_NEAR = 128;

	/** The air round the client's player, as the server says (null: none of a room's). */
	public static volatile @Nullable Air clientAir;

	private static final Map<Level, Rooms> LEVELS = WorldMemory.ofServer(new IdentityHashMap<>());
	private static final Map<UUID, Integer> TOLD = WorldMemory.ofPlayers(new HashMap<>());

	static {
		WorldMemory.ofServer(() -> clientAir = null);
		WorldMemory.ofClient(() -> clientAir = null);
	}

	/** A sealed room being kept: its cells and walls, its plants, and how much of its air is made (0 to 1, at most {@link #target}). */
	public static final class Room {
		final RoomFinder.Room shape;
		final double target;
		/** Its cells, to pick from for particles. */
		final long[] cells;
		double made;
		/** The box round its cells. */
		private final AABB bounds;
		/** Where it was broken open, while its air leaks out (see {@link RoomFinder#leakPerTick}); null while it is sealed. */
		@Nullable BlockPos breach;

		Room(RoomFinder.Room shape, double made) {
			this.shape = shape;
			this.target = shape.target();
			this.made = Math.min(made, target);
			this.cells = shape.open().toLongArray();
			int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

			for (long cell : cells) {
				minX = Math.min(minX, BlockPos.getX(cell));
				minY = Math.min(minY, BlockPos.getY(cell));
				minZ = Math.min(minZ, BlockPos.getZ(cell));
				maxX = Math.max(maxX, BlockPos.getX(cell));
				maxY = Math.max(maxY, BlockPos.getY(cell));
				maxZ = Math.max(maxZ, BlockPos.getZ(cell));
			}

			this.bounds = new AABB(minX, minY, minZ, maxX + 1, maxY + 1, maxZ + 1);
		}

		/** The box round its cells. */
		public AABB bounds() {
			return bounds;
		}

		/** Whether it has been broken open and its air is leaking out. */
		public boolean leaking() {
			return breach != null;
		}

		public @Nullable Air air() {
			return RoomFinder.air(made);
		}

		public int volume() {
			return shape.volume();
		}

		public int plants() {
			return shape.plants();
		}

		/** How much of its air is made: 0 to 1. */
		public double made() {
			return made;
		}

		long anyCell() {
			return shape.open().iterator().nextLong();
		}
	}

	/** The rooms in one level, by their cells and their walls, and where walls were set lately. */
	static final class Rooms {
		final List<Room> all = new ArrayList<>();
		final Long2ObjectOpenHashMap<Room> byCell = new Long2ObjectOpenHashMap<>(), byWall = new Long2ObjectOpenHashMap<>();
		final Long2LongOpenHashMap wallsSet = new Long2LongOpenHashMap();

		void add(Room room) {
			all.add(room);

			for (LongIterator it = room.shape.open().iterator(); it.hasNext();) {
				byCell.put(it.nextLong(), room);
			}

			for (LongIterator it = room.shape.walls().iterator(); it.hasNext();) {
				byWall.put(it.nextLong(), room);
			}
		}

		void remove(Room room) {
			all.remove(room);

			for (LongIterator it = room.shape.open().iterator(); it.hasNext();) {
				byCell.remove(it.nextLong(), room);
			}

			for (LongIterator it = room.shape.walls().iterator(); it.hasNext();) {
				byWall.remove(it.nextLong(), room);
			}
		}
	}

	private SealedRooms() {
	}

	/** Whether air gets past a block: not through full blocks, glass, closed doors and trapdoors. */
	public static boolean seals(Level level, BlockPos pos, BlockState state) {
		Block block = state.getBlock();

		if (block instanceof DoorBlock) {
			return !state.getValue(DoorBlock.OPEN);
		}

		if (block instanceof TrapDoorBlock) {
			return !state.getValue(TrapDoorBlock.OPEN);
		}

		if (state.is(Blocks.GLASS_PANE) || block instanceof StainedGlassPaneBlock) {
			return true;
		}

		return state.isCollisionShapeFullBlock(level, pos);
	}

	private static RoomFinder.Cells cells(ServerLevel level) {
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		return (x, y, z) -> {
			at.set(x, y, z);

			if (y < level.getMinY() || y >= level.getMaxY() || !ThereNow.is(level, x, z) || !Seams.holdsCell(x, y, z)) {
				return RoomFinder.Cell.LEAK;
			}

			BlockState state = level.getBlockState(at);
			boolean plant = state.is(MAKES_AIR);

			if (seals(level, at, state)) {
				return plant ? RoomFinder.Cell.WALL_PLANT : RoomFinder.Cell.WALL;
			}

			return plant ? RoomFinder.Cell.OPEN_PLANT : RoomFinder.Cell.OPEN;
		};
	}

	/** The air of the sealed room a cell is in, on the server; null if it is in none known, or the room has none yet. */
	public static @Nullable Air airAt(Level level, BlockPos pos) {
		Rooms rooms = LEVELS.get(level);
		Room room = rooms == null ? null : rooms.byCell.get(pos.asLong());
		return room == null ? null : room.air();
	}

	/** The room a cell is in, as found or kept on the server, or null: for {@code /oc room} and tests. */
	public static @Nullable Room roomAt(Level level, BlockPos pos) {
		Rooms rooms = LEVELS.get(level);
		return rooms == null ? null : rooms.byCell.get(pos.asLong());
	}

	/** A description of a room, for {@code /oc room}: its size, plants, and air. */
	public static Component describe(@Nullable Room room) {
		if (room == null) {
			return Component.translatable("outercraft.room.none");
		}

		int volume = room.shape.volume();
		Air air = room.air();
		return Component.translatable("outercraft.room", volume, room.shape.plants(), RoomFinder.plantsNeeded(volume), (int) Math.floor(100 * room.made + 1e-9),
				air == null ? Component.translatable("outercraft.room.too_little") : Words.air(air));
	}

	/**
	 * Every tick, rooms broken open leak (their torches put out once the air is gone); every
	 * {@link #PUFF_EVERY} ticks, the air seen moving in rooms near players; every {@link #EVERY} ticks:
	 * rooms' air filled, rooms found round
	 * players and their air told, rooms far from everyone forgotten.
	 */
	public static void tick(MinecraftServer server) {
		boolean step = server.getTickCount() % EVERY == 0, puffs = server.getTickCount() % PUFF_EVERY == 0;

		for (ServerLevel level : server.getAllLevels()) {
			if (!UniverseDimension.is(level)) {
				continue;
			}

			Rooms rooms = LEVELS.computeIfAbsent(level, l -> new Rooms());
			Universe before = Universe.enter(UniverseDimension.universe(level));

			try {
				tick(server, level, rooms, step, puffs);
			} finally {
				Universe.leave(before);
			}
		}
	}

	private static void tick(MinecraftServer server, ServerLevel level, Rooms rooms, boolean step, boolean puffs) {
		{

			// Rooms broken open leak tick by tick (a small one empties in under a second).
			for (Room room : List.copyOf(rooms.all)) {
				if (room.leaking()) {
					boolean had = room.air() != null;
					RoomPull.tick(level, room);
					room.made = Math.max(0, room.made - RoomFinder.leakPerTick(room.volume()));

					if (had && room.air() == null) {
						putOut(level, room);
					}

					if (room.made <= 0) {
						rooms.remove(room);
					}
				}
			}

			if (puffs) {
				puffs(level, rooms);
			}

			if (!step) {
				return;
			}

			long now = level.getGameTime();
			rooms.wallsSet.long2LongEntrySet().removeIf(e -> now - e.getLongValue() > RECENT);

			for (Room room : rooms.all) {
				if (!room.leaking()) {
					room.made = Math.min(room.target, room.made + EVERY / (double) REFILL_TICKS);
				}
			}

			for (ServerPlayer player : level.players()) {
				Air air = null;

				if (LocalAir.airAt(player.getX(), player.getEyeY(), player.getZ()) != Air.BREATHABLE) {
					BlockPos eye = BlockPos.containing(player.getEyePosition());
					Room room = rooms.byCell.get(eye.asLong());

					if (room == null) {
						room = discover(level, rooms, eye, now);
					}

					air = room == null ? null : room.air();
				}

				int told = air == null ? -1 : air.ordinal();
				Integer before = TOLD.put(player.getUUID(), told);

				if (before == null || before != told) {
					ServerPlayNetworking.send(player, new RoomAirPayload(told));
				}
			}

			rooms.all.stream().filter(room -> {
				BlockPos at = BlockPos.of(room.anyCell());
				return level.players().stream().noneMatch(p -> p.blockPosition().distSqr(at) < KEEP_NEAR * KEEP_NEAR);
			}).toList().forEach(rooms::remove);
		}
	}

	/**
	 * The air seen moving: in a room leaking, puffs swept from all over it toward where it was broken
	 * open, faster the farther; in a sealed room still filling, puffs rising gently from its plants.
	 */
	private static void puffs(ServerLevel level, Rooms rooms) {
		RandomSource random = level.getRandom();

		for (Room room : rooms.all) {
			BlockPos any = BlockPos.of(room.cells[0]);

			if (level.getNearestPlayer(any.getX() + 0.5, any.getY() + 0.5, any.getZ() + 0.5, PUFFS_SEEN, false) == null) {
				continue;
			}

			if (room.breach != null) {
				if (room.made <= 0) {
					continue;
				}

				double bx = room.breach.getX() + 0.5, by = room.breach.getY() + 0.5, bz = room.breach.getZ() + 0.5;
				int puffs = Math.min(10, 2 + room.volume() / 30);

				for (int i = 0; i < puffs; i++) {
					long cell = room.cells[random.nextInt(room.cells.length)];
					double x = BlockPos.getX(cell) + random.nextDouble(), y = BlockPos.getY(cell) + random.nextDouble(), z = BlockPos.getZ(cell) + random.nextDouble();
					double dx = bx - x, dy = by - y, dz = bz - z, far = Math.sqrt(dx * dx + dy * dy + dz * dz);

					if (far > 0.3) {
						level.sendParticles(ParticleTypes.CLOUD, x, y, z, 0, dx / far, dy / far, dz / far, Math.min(0.7, 0.2 + far * 0.06));
					}
				}
			} else if (room.made < room.target && room.shape.plants() > 0) {
				int puffs = Math.min(5, 2 + room.shape.plants() / 10);

				for (int i = 0; i < puffs; i++) {
					long plant = room.shape.plantCells().getLong(random.nextInt(room.shape.plants()));
					// Over a plant in the room, or on top of one in its floor or walls (grass, leaves).
					double up = room.shape.open().contains(plant) ? 0.4 : 1.1;
					level.sendParticles(ParticleTypes.CLOUD, BlockPos.getX(plant) + 0.2 + 0.6 * random.nextDouble(), BlockPos.getY(plant) + up,
							BlockPos.getZ(plant) + 0.2 + 0.6 * random.nextDouble(), 0, 0, 1, 0, 0.05);
				}
			}
		}
	}

	/** The sealed room round a cell, if there is one, kept from now on: empty if a wall of it was just set, otherwise with all its air. */
	private static @Nullable Room discover(ServerLevel level, Rooms rooms, BlockPos cell, long now) {
		RoomFinder.Room shape = RoomFinder.find(cells(level), cell.getX(), cell.getY(), cell.getZ());

		if (shape == null) {
			return null;
		}

		boolean justClosed = false;

		for (LongIterator it = shape.walls().iterator(); it.hasNext() && !justClosed;) {
			justClosed = rooms.wallsSet.containsKey(it.nextLong());
		}

		Room room = new Room(shape, justClosed ? 0 : 1);
		rooms.add(room);
		return room;
	}

	/**
	 * After a block is set in the universe dimension (on the server): a wall set is noted, and any room
	 * the block is in, or walls, or touches, is worked out again.
	 */
	public static void changed(Level level, BlockPos pos, BlockState state) {
		if (!(level instanceof ServerLevel server) || !UniverseDimension.is(level)) {
			return;
		}

		Rooms rooms = LEVELS.computeIfAbsent(level, l -> new Rooms());

		if (seals(level, pos, state)) {
			rooms.wallsSet.put(pos.asLong(), level.getGameTime());
		}

		if (rooms.all.isEmpty()) {
			return;
		}

		List<Room> touched = new ArrayList<>();
		addIfAny(touched, rooms, pos.asLong());

		for (Direction side : Direction.values()) {
			addIfAny(touched, rooms, pos.relative(side).asLong());
		}

		for (Room room : touched) {
			rooms.remove(room);
			RoomFinder.Room shape = null;
			RoomFinder.Cells cells = cells(server);

			// From a cell of it still open (the block set may have filled the one tried first).
			for (LongIterator it = room.shape.open().iterator(); it.hasNext() && shape == null;) {
				long cell = it.nextLong();
				int x = BlockPos.getX(cell), y = BlockPos.getY(cell), z = BlockPos.getZ(cell);

				if (cells.at(x, y, z).open()) {
					shape = RoomFinder.find(cells, x, y, z);
					break;
				}
			}

			if (shape != null) {
				// Still (or again) sealed: it keeps what air it has, thinned if it got bigger.
				rooms.add(new Room(shape, room.made * Math.min(1, room.shape.volume() / (double) shape.volume())));
			} else {
				// Broken open: its air leaks out from now on, toward here.
				if (room.breach == null) {
					room.breach = pos.immutable();
				}

				rooms.add(room);
			}
		}
	}

	private static void addIfAny(List<Room> touched, Rooms rooms, long cell) {
		for (Room room : new Room[] {rooms.byCell.get(cell), rooms.byWall.get(cell)}) {
			if (room != null && !touched.contains(room)) {
				touched.add(room);
			}
		}
	}

	/** A room's air gone: its torches and lanterns burn out, its fires and flames go out, where the world has no air. */
	private static void putOut(ServerLevel level, Room room) {
		for (LongIterator it = room.shape.open().iterator(); it.hasNext();) {
			BlockPos pos = BlockPos.of(it.nextLong());
			BlockState state = level.getBlockState(pos);

			if (state.is(BlockTags.FIRE)) {
				if (Flames.vacuumAt(level, pos)) {
					level.removeBlock(pos, false);
				}
			} else if (BurntOut.burnsOut(state) || state.is(Flames.LIT_BY_FLAME)) {
				BlockState out = Flames.asItCanBe(level, pos, state);

				if (out != state) {
					level.setBlock(pos, out, Block.UPDATE_ALL);
				}
			}
		}
	}

	/** On the client, what the server said of the air round its player. */
	public static void heard(int air) {
		clientAir = air < 0 ? null : Air.values()[air];
	}
}
