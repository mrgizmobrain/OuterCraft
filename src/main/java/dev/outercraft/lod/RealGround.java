package dev.outercraft.lod;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.shapes.VoxelShape;

import dev.outercraft.OuterCraft;
import dev.outercraft.WorldMemory;
import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.math.CubeFace;
import dev.outercraft.math.FaceTransform;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.GiantClouds;
import dev.outercraft.worldgen.PlanetBiome;
import dev.outercraft.worldgen.PlanetTerrain;

/**
 * What the chunks of planets' faces really look like from afar, trees, structures and builds and all:
 * a summary of every chunk the server has made, kept on disk, and sent to players for the chunks round
 * them along their face, where clients draw it in place of the far ground worked out from the seed
 * (see {@code GroundRings}). Chunks round players that have never been made are made in the background,
 * a few at a time while the server has time to spare, as Distant Horizons' distant generation does.
 *
 * <p>A summary has, for each column ({@code x + 16 * z} in the chunk), {@link #PER_COLUMN} numbers: the
 * top of its ground (anything solid, or water, below any leaves) and the block there, the bottom and
 * top of any leaves over it and their block, and under water (or lava) the top of the floor and its
 * block (0 if none was found: near an edge, the cells under a deep sea can be the neighboring face's),
 * and the biome at its top (as {@link dev.outercraft.worldgen.PlanetBiome#ordinal} + 1; 0 for none of
 * planets; in its low 12 bits, see {@link #biomeOf}; and above those, the biome as the game has it, {@link #realBiomeOf}),
 * which tints grass, leaves and water, and the brightest
 * light anything on its ground gives off (a torch, a lantern, lava; {@link #glowOf}), so lights show from afar
 * at night, and apart from it that of what hovers over it ({@link #hungGlowOf}; since 2026-12-24); and the log of a tree's trunk standing in the column under its crown (0 if none). A tree's logs
 * under or among its leaves are not the ground (taken for it, a far tree stood as a pillar from the ground to
 * its top), and its crown ends where two blocks of air come under its leaves (a bush under a tree is not part of
 * it; taken for it, the crown hung to the ground). On land, the two numbers that under water say what its floor is are
 * the two blocks under the top (or the top's own, where those are air), the higher one last, for the sides of slopes
 * (since 2026-12-23; until a chunk summed up before is loaded again, they are 0); and the leaves' block has
 * {@link #SNOWY_CROWN} with it where snow lies on them. Something hovering over the ground (a floating rock, a bridge, an
 * arch) is kept as a crown is, with {@link #HOVERING}: its top block, and for a trunk's log the block its sides show, with how
 * many blocks deep its top one goes ({@link #hungCap}; since 2026-12-23; taken for the ground, floating rocks were pillars standing in the sea). A gas giant's
 * ground is its deck of cloud, with nothing under it (since 2026-12-24; its islands were taken for it, and its deck was full of holes from afar). The last number
 * is what stands on the ground without being part of it: grass, flowers, a torch, a carpet ({@link #standing}; since 2026-12-25). Heights are above the face's nominal surface, as
 * {@link PlanetTerrain#groundOffset} gives them, and blocks are by {@link Block#getId} (0: none).
 *
 * <p>Each galaxy's universe keeps its own ({@link Store}, Phase 7f): home's in the world's folder's
 * {@code outercraft_far_ground}, as it always was, galaxy n's in {@code outercraft_far_ground_galaxy_n} beside it.
 *
 * <p>Server thread only.
 */
public final class RealGround {
	public static final int PER_COLUMN = 10;
	public static final int SIZE = 256 * PER_COLUMN;
	/** How many numbers a column had before 2026-12-25: the same but the last. */
	static final int PER_COLUMN_BEFORE = PER_COLUMN - 1;
	/** What such a summary has for the last once it is as long as the others: nobody has looked. */
	static final int NOT_SEEN = -1;

	/** What a summary's number for a crown's leaves is their block's, and whether snow lies on them. */
	static final int CROWN_BLOCK = 0x1FFF_FFFF, SNOWY_CROWN = 1 << 30;
	/** And whether it is no crown, but something else hovering over the ground. */
	public static final int HOVERING = 1 << 29;

	/** For something hovering, a summary's number for its sides is their block's, and above that how many blocks under its top still are of its top block, less one. */
	private static final int CAP_SHIFT = 24, CAP_MOST = 32, SIDE_BLOCK = (1 << CAP_SHIFT) - 1;

	/** The block the sides of something hovering show, below its {@link #hungCap}. */
	static int hungSide(int value) {
		return value & SIDE_BLOCK;
	}

	/** How many blocks down from its top the sides of something hovering show its top block. */
	static int hungCap(int value) {
		return (value >>> CAP_SHIFT) + 1;
	}

	static int hung(int side, int cap) {
		return side & SIDE_BLOCK | Math.clamp(cap - 1, 0, CAP_MOST - 1) << CAP_SHIFT;
	}

	/** A summary's number for what stands on a column's ground is its lowest block's, and above that how many blocks of the like stand there on one another. */
	private static final int HIGH_SHIFT = 24, HIGH_MOST = 127, STANDING_BLOCK = (1 << HIGH_SHIFT) - 1;

	/** The block that stands on a column's ground without being part of it (see {@link #isOnTheGround}); 0 for none, or none known. */
	public static int standing(int value) {
		return value == NOT_SEEN ? 0 : value & STANDING_BLOCK;
	}

	/** How many blocks high it, and more of the like on it, stand there. */
	public static int standingHigh(int value) {
		return value == NOT_SEEN ? 0 : value >>> HIGH_SHIFT;
	}

	static int standing(BlockState state, int high) {
		return Block.getId(state) & STANDING_BLOCK | Math.min(high, HIGH_MOST) << HIGH_SHIFT;
	}

	/** A summary from when a column had fewer numbers, as long as they are now. */
	static int[] widened(int[] before) {
		int[] summary = new int[SIZE];

		for (int column = 0; column < 256; column++) {
			System.arraycopy(before, column * PER_COLUMN_BEFORE, summary, column * PER_COLUMN, PER_COLUMN_BEFORE);
			summary[column * PER_COLUMN + PER_COLUMN_BEFORE] = NOT_SEEN;
		}

		return summary;
	}

	/** How many chunks round a player, along their face, are sent, and made where never made. */
	public static final int REACH = 32;

	/** Summaries are sent, and what to make chosen, this often (ticks). */
	private static final int EVERY = 10;
	/** At most this many summaries go to a player each time; and so many to a packet. */
	private static final int SENDS = 64, PER_PACKET = 16;
	/**
	 * At most this many chunks are being made for the far ground at once: this few while the server's ticks take less than {@link #SPARE_NANOS}
	 * (none if they take longer), and this many while they take less than {@link #IDLE_NANOS}. Making them is the game's worker threads' work, so
	 * more at once are made that much faster, and hardly cost the server anything (measured on 2026-12-23 with six cores: 2 at once, 9 a second and
	 * ticks of 1.8 ms; 8 at once, 37 a second and 2.1 ms). One not made within {@link #MAKING_TICKS} is given up on (tried again later).
	 */
	private static final int FEW = 2, MANY = Math.clamp(Runtime.getRuntime().availableProcessors() / 2, FEW, 8), MAKING_TICKS = 600;
	private static final long SPARE_NANOS = 25_000_000L, IDLE_NANOS = 8_000_000L;
	/** None are made for this long (ticks) after a player has jumped somewhere (teleported, or gone fast), while the chunks round them load; nor while the server has this many tasks waiting. */
	private static final int QUIET = 200, BUSY = 16;
	/** How far down from a column's highest block it is looked through for its ground. */
	static final int SCAN = 128;
	/** As high as a carpet, or a lily pad: what is no higher lies on the ground. */
	private static final double FLAT = 0.125;
	/** What hovers over the ground is no thicker than this, and has at least so much air under it (blocks), lit by the sky from beside it (a cave's roof is the ground). */
	private static final int HOVER_THICKEST = 24, HOVER_GAP = 6;
	/** Summaries are written out this often (ticks), and when the server stops. */
	private static final int SAVE_EVERY = 1200;

	/** What one galaxy's universe level keeps. */
	private static final class Store {
		final ServerLevel level;
		final GroundRegions regions;
		/** How many times each chunk has been summed up since the server started: a player is sent a chunk again when it has been since. */
		final Map<Long, Integer> versions = new HashMap<>();
		final Map<UUID, Map<Long, Integer>> sent = new HashMap<>();
		/** Chunks being made for the far ground (with the server tick each was asked for), and those to make next, nearest a player first. */
		final Map<Long, Integer> makingNow = new HashMap<>();
		final List<Long> toMake = new ArrayList<>();
		/** Where each player's chunk was when last looked at, and until when (server ticks) no chunks are made. */
		final Map<UUID, Long> where = new HashMap<>();
		int quietUntil;

		Store(ServerLevel level, Path folder) {
			this.level = level;
			regions = new GroundRegions(folder, FILES);
		}
	}

	private static final ExecutorService FILES = GroundRegions.thread("OuterCraft far ground saving");

	/** Each galaxy's universe's, by the galaxy's number, as each is first wanted once the server has started. */
	private static final Map<Integer, Store> STORES = new HashMap<>();
	/** The world's folder, while the server runs a world of OuterCraft's. */
	private static @Nullable Path root;

	static {
		WorldMemory.ofServer(RealGround::stopped);
		WorldMemory.ofPlayers(RealGround::left);
	}

	/** A column's biome from its summary's last number (as {@link dev.outercraft.worldgen.PlanetBiome#ordinal} + 1; 0 for none). */
	public static int biomeOf(int value) {
		return value & 0xFFF;
	}

	/** How many biomes a summary can tell apart by their own registry numbers (see {@link #realBiomeOf}). */
	private static final int REAL_BIOMES = 1 << 12;

	/**
	 * A column's biome as the game has it (Terralith's, Biomes O' Plenty's, or vanilla's own), from its summary's
	 * last number: its number in the biome registry (which the server sends the client in the same order) + 1;
	 * 0 for none known (summaries from before 2026-12-08, or past {@link #REAL_BIOMES}).
	 */
	public static int realBiomeOf(int value) {
		return value >>> 20;
	}

	/** The brightest light given off on a column's ground, 0 to 15, from its summary's last number (0 in summaries from before 2026-12-07). */
	public static int glowOf(int value) {
		return (value >>> 16) & 15;
	}

	/** Likewise of what hovers over a column's ground (the lamps on a bridge, or on a floating base), from its summary's last number. */
	public static int hungGlowOf(int value) {
		return (value >>> 12) & 15;
	}

	/** For tests: how many chunks have been summed up, and asked to be made, since the server started. */
	public static int summed, made;

	private RealGround() {
	}

	public static void load(MinecraftServer server) {
		forget();

		if (UniverseDimension.is(server.overworld())) {
			root = server.getWorldPath(LevelResource.ROOT);

			for (ServerLevel level : server.getAllLevels()) {
				store(level);
			}
		}
	}

	private static void forget() {
		STORES.clear();
		root = null;
		summed = made = 0;
	}

	/** The server has stopped, its chunks all unloaded (and summed up): what they came to is written out, then forgotten here. */
	private static void stopped() {
		save();
		// (Waited for, before the next world may read it.)
		STORES.values().forEach(store -> store.regions.finish());
		forget();
	}

	/** A universe level's store, or null for a level that is none (or none is running). */
	private static @Nullable Store store(Level level) {
		if (root == null || !(level instanceof ServerLevel server) || !UniverseDimension.is(level)) {
			return null;
		}

		int galaxy = Galaxies.number(level);
		Store store = STORES.get(galaxy);

		if (store == null || store.level != server) {
			if (store != null) {
				store.regions.save();
			}

			store = new Store(server, root.resolve(galaxy == 0 ? "outercraft_far_ground" : "outercraft_far_ground_galaxy_" + galaxy));
			STORES.put(galaxy, store);
		}

		return store;
	}

	/** A player has left: what they were sent is forgotten. */
	private static void left(UUID player) {
		for (Store store : STORES.values()) {
			store.sent.remove(player);
			store.where.remove(player);
		}
	}

	/** A chunk has been loaded: summed up if new, or if it never was (or before what is under its top was noted). */
	public static void loaded(ServerLevel level, LevelChunk chunk, boolean generated) {
		Store store = store(level);

		if (store == null) {
			return;
		}

		long key = chunk.getPos().pack();
		int[] known = store.regions.now(key);

		// (What is on disk of it is read in the background; until it has been, a chunk is summed up again, which takes far less than
		// waiting for it here would: a file held up the server for a twentieth of a second.)
		if (generated || known == null || isOld(known, deckOf(frameOf(store, chunk)) != null)) {
			store.regions.ready(key);
			sumUp(store, chunk);
		}

		store.makingNow.remove(key);
	}

	/** What is on top of a chunk has changed: summed up again. */
	public static void changed(ServerLevel level, LevelChunk chunk) {
		Store store = store(level);

		if (store != null) {
			sumUp(store, chunk);
		}
	}

	/** The face's map a chunk is in; null for none. */
	private static @Nullable Frame frameOf(Store store, LevelChunk chunk) {
		Frame frame = UniverseDimension.universe(store.level).groundFrameAt(chunk.getPos().getMinBlockX() + 8, chunk.getPos().getMinBlockZ() + 8);
		return frame != null && frame.isFace() ? frame : null;
	}

	/** The clouds of the gas giant a map is of; null for the map of anything else. */
	private static @Nullable GiantClouds deckOf(@Nullable Frame frame) {
		return frame != null && PlanetTerrain.of(frame.body()).isGiant() ? GiantClouds.of(frame.body()) : null;
	}

	/**
	 * Whether a summary is from before what is under a column's top was noted, or plants on and in water were left out (2026-12-23): it has
	 * land without, or such plants. Or a gas giant's from before its deck was (2026-12-24), or with none in it. Or something hovers there with
	 * air for its sides, or nobody has looked for what stands on the ground (2026-12-25).
	 */
	static boolean isOld(int[] summary, boolean giant) {
		if (giant && !hasDeck(summary)) {
			return true;
		}

		for (int at = 0; at < SIZE; at += PER_COLUMN) {
			if (summary[at + 9] == NOT_SEEN || (summary[at + 4] & HOVERING) != 0 && hungSide(summary[at + 8]) == 0) {
				return true;
			}

			if (summary[at + 1] == 0) {
				continue;
			}

			BlockState top = Block.stateById(summary[at + 1]);

			if (summary[at + 6] == 0 && top.getFluidState().isEmpty() || top.is(Blocks.LILY_PAD) || standsInWater(top, EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
				return true;
			}
		}

		return false;
	}

	/** Whether there is any of a gas giant's deck in one of its chunks' summaries. */
	static boolean hasDeck(int[] summary) {
		int cloud = Block.getId(Blocks.POWDER_SNOW.defaultBlockState());

		for (int at = 0; at < SIZE; at += PER_COLUMN) {
			if (summary[at + 1] == cloud) {
				return true;
			}
		}

		return false;
	}

	/** Whether a block is not the ground, as seen from afar: a plant, a torch, or as flat as a carpet or a lily pad. (Snow is, however thin; and powder snow, though one sinks into it.) */
	private static boolean isOnTheGround(BlockState state, BlockGetter level, BlockPos pos) {
		if (!state.getFluidState().isEmpty() || state.is(Blocks.SNOW) || state.is(Blocks.POWDER_SNOW)) {
			return false;
		}

		VoxelShape shape = state.getCollisionShape(level, pos);
		return shape.isEmpty() || shape.max(Direction.Axis.Y) <= FLAT;
	}

	/** Whether a block is a plant or the like in water, as seagrass is: from afar, it is the water. */
	private static boolean standsInWater(BlockState state, BlockGetter level, BlockPos pos) {
		return !(state.getBlock() instanceof LiquidBlock) && !state.getFluidState().isEmpty() && state.getCollisionShape(level, pos).isEmpty();
	}

	/** For tests: a chunk of home's galaxy's summary; null if it has none. */
	public static int @Nullable [] summary(long chunk) {
		Store store = STORES.get(0);
		return store == null ? null : store.regions.ask(chunk);
	}

	private static void sumUp(Store store, LevelChunk chunk) {
		Frame frame = frameOf(store, chunk);

		if (frame == null) {
			return;
		}

		GiantClouds deck = deckOf(frame);
		int[] summary = sumUp(chunk, frame.transform(), frame.body().halfWidth(), deck == null ? 0 : deck.deckFloor());
		long key = chunk.getPos().pack();
		summed++;

		// Unchanged (a chunk let go of as it was, or changed out of sight below its top): not sent again.
		if (Arrays.equals(store.regions.now(key), summary)) {
			return;
		}

		store.regions.put(key, summary);
		store.versions.merge(key, 1, Integer::sum);
	}

	/**
	 * Sums up a chunk of a face's map.
	 *
	 * @param halfWidth the body's
	 * @param floor the lowest cell looked at, above the body's center: its deck hides all that is under a gas giant's
	 */
	static int[] sumUp(LevelChunk chunk, FaceTransform map, int halfWidth, int floor) {
		int[] summary = new int[SIZE];
		// The world height of the face's nominal surface.
		int surface = map.originY() + halfWidth;
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int x0 = chunk.getPos().getMinBlockX(), z0 = chunk.getPos().getMinBlockZ();
		Registry<Biome> biomes = chunk.getLevel().registryAccess().lookupOrThrow(Registries.BIOME);
		// (The last column's biome, and its number: mostly the next one's too.)
		Holder<Biome> last = null;
		int number = 0;

		for (int z = 0; z < 16; z++) {
			for (int x = 0; x < 16; x++) {
				int at = (x + 16 * z) * PER_COLUMN;
				int top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
				// The lowest cell of the column the face can hold. (Those under it are its neighbor's, and empty in this map: the ground of a hill
				// that reaches out over the edge ends there, and hovers over nothing.)
				int lowest = Math.max(map.originY() + Math.max(floor, PlanetTerrain.lowestHeld(x0 + x - map.originX(), z0 + z - map.originZ())), chunk.getMinY());
				int crownTop = Integer.MIN_VALUE, crownBottom = 0, glow = 0, hungGlow = 0, gap = 0, cap = 1;
				BlockState leaves = null, log = null, hovering = null, hoveringSide = null;
				// Under a crown's leaves: still in it, or below it (the crown has ended). And whether any tree has been seen here.
				boolean crownEnded = false, snowy = false, tree = false;
				// What was last passed that is no ground: the lowest block of it, and how many of the like are on one another.
				BlockState stands = null;
				int standsAt = Integer.MAX_VALUE, high = 0;

				for (int y = top; y >= Math.max(top - SCAN, lowest); y--) {
					BlockState state = chunk.getBlockState(pos.set(x0 + x, y, z0 + z));

					if (state.isAir()) {
						if (leaves != null && ++gap >= 2) {
							crownEnded = true;
						}

						continue;
					}

					glow = Math.max(glow, state.getLightEmission());

					// (Seagrass in the shallows, taken for the ground, was a green block standing in the sea.)
					if (standsInWater(state, chunk, pos)) {
						state = state.getFluidState().createLegacyBlock();
					}

					// (Bamboo stands as thick as leaves do, from the ground up: taken for the ground, bamboo jungles were brown pillars from afar.)
					if (isCrown(state)) {
						tree = true;

						// (Under something hovering, a tree is let go: there is room for one of the two.)
						if (hovering != null) {
							continue;
						}

						if (leaves == null) {
							leaves = state;
							crownTop = y + 1;
						}

						if (!crownEnded) {
							crownBottom = y;
							gap = 0;
						}

						continue;
					}

					// A tree's trunk (and the logs among its leaves) under its crown.
					if (tree && isTrunk(state)) {
						continue;
					}

					// Snow lying on a tree's crown is not the ground under it (taken for it, a snowy tree stood as a white pillar).
					if (state.is(Blocks.SNOW)) {
						boolean onLeaves = chunk.getBlockState(pos.set(x0 + x, y - 1, z0 + z)).is(BlockTags.LEAVES);
						pos.set(x0 + x, y, z0 + z);

						if (onLeaves) {
							snowy |= leaves == null;
							continue;
						}
					}

					if (isOnTheGround(state, chunk, pos)) {
						high = standsAt == y + 1 ? high + 1 : 1;
						stands = state;
						standsAt = y;
						continue;
					}

					// Something hovering over the ground, with the tree on it if there is one; the ground is under it.
					if (hovering == null && !(state.getBlock() instanceof LiquidBlock)) {
						int bottom = hoversDownTo(chunk, pos, x0 + x, y, z0 + z, lowest);

						if (bottom <= y) {
							hovering = leaves == null ? state : snowy ? Blocks.SNOW_BLOCK.defaultBlockState() : leaves;
							hoveringSide = sideOf(chunk, pos, x0 + x, bottom, y, z0 + z);

							if (leaves == null) {
								crownTop = y + 1;

								while (cap < 4 && y - cap >= bottom && chunk.getBlockState(pos.set(x0 + x, y - cap, z0 + z)) == state) {
									cap++;
								}
							} else {
								cap = crownTop - y - 1;
							}

							crownBottom = bottom;
							leaves = null;
							y = bottom;
							// (Its lights are its own: the ground under it is not lit by them.)
							hungGlow = glow;
							glow = 0;
							continue;
						}
					}

					summary[at] = y + 1 - surface;
					summary[at + 1] = Block.getId(state);
					summary[at + 9] = standsAt == y + 1 ? standing(stands, high) : 0;
					// A trunk stands on the ground (a branch higher up is no trunk).
					BlockState onIt = chunk.getBlockState(pos.set(x0 + x, y + 1, z0 + z));

					if (leaves != null && isTrunk(onIt)) {
						log = onIt;
					}

					Holder<Biome> real = chunk.getNoiseBiome(QuartPos.fromBlock(x0 + x), QuartPos.fromBlock(y), QuartPos.fromBlock(z0 + z));

					if (real != last) {
						PlanetBiome biome = real.unwrapKey().map(PlanetBiome::byKey).orElse(null);
						int realId = biomes.getId(real.value());
						number = (biome == null ? 0 : biome.ordinal() + 1) | (realId >= 0 && realId < REAL_BIOMES - 1 ? realId + 1 : 0) << 20;
						last = real;
					}

					summary[at + 7] = number;

					// Under water, its floor.
					if (state.getBlock() instanceof LiquidBlock) {
						for (int below = y - 1; below >= Math.max(y - SCAN, chunk.getMinY()); below--) {
							BlockState under = chunk.getBlockState(pos.set(x0 + x, below, z0 + z));

							if (under.isAir()) {
								break;
							}

							if (under.getFluidState().isEmpty() || !under.getCollisionShape(chunk, pos).isEmpty()) {
								summary[at + 5] = below + 1 - surface;
								summary[at + 6] = Block.getId(under);
								break;
							}
						}
					} else {
						summary[at + 6] = under(chunk, pos.set(x0 + x, y - 1, z0 + z), state);
						summary[at + 5] = under(chunk, pos.set(x0 + x, y - 2, z0 + z), state);
					}

					break;
				}

				summary[at + 7] |= Math.min(glow, 15) << 16 | Math.min(hungGlow, 15) << 12;

				if (hovering != null) {
					summary[at + 2] = crownBottom - surface;
					summary[at + 3] = crownTop - surface;
					summary[at + 4] = Block.getId(hovering) | HOVERING;
					summary[at + 8] = hung(Block.getId(hoveringSide), cap);
				} else if (leaves != null) {
					summary[at + 2] = crownBottom - surface;
					summary[at + 3] = crownTop - surface;
					summary[at + 4] = Block.getId(leaves) | (snowy ? SNOWY_CROWN : 0);
					summary[at + 8] = log == null ? 0 : Block.getId(log);
				}
			}
		}

		return summary;
	}

	/** Whether a block is a tree's crown: leaves, bamboo, or the hat of a giant fungus or mushroom (taken for the ground, a mushroom stood as a pillar as wide as its cap). */
	private static boolean isCrown(BlockState state) {
		return state.is(BlockTags.LEAVES) || state.is(Blocks.BAMBOO) || state.is(BlockTags.WART_BLOCKS) || state.is(Blocks.SHROOMLIGHT) || state.is(Blocks.RED_MUSHROOM_BLOCK)
				|| state.is(Blocks.BROWN_MUSHROOM_BLOCK);
	}

	private static boolean isTrunk(BlockState state) {
		return state.is(BlockTags.LOGS) || state.is(Blocks.MUSHROOM_STEM);
	}

	/** The lowest block of what a column's top block, at y, is the top of, if that hovers over the ground (a gap being of cells from {@code lowest} up); y + 1 if it is the ground. */
	private static int hoversDownTo(LevelChunk chunk, BlockPos.MutableBlockPos pos, int x, int y, int z, int lowest) {
		// (Any gap long enough holds one of every so many blocks.)
		for (int in = y - HOVER_GAP; in > y - HOVER_THICKEST - HOVER_GAP && in >= lowest; in -= HOVER_GAP) {
			if (!chunk.getBlockState(pos.set(x, in, z)).isAir()) {
				continue;
			}

			int bottom = in + 1, floor = in - 1;

			while (chunk.getBlockState(pos.set(x, bottom, z)).isAir()) {
				bottom++;
			}

			while (bottom - 1 - floor < HOVER_GAP && floor >= lowest && chunk.getBlockState(pos.set(x, floor, z)).isAir()) {
				floor--;
			}

			if (bottom - 1 - floor >= HOVER_GAP && chunk.getLevel().getBrightness(LightLayer.SKY, pos.set(x, bottom - HOVER_GAP, z)) > 0) {
				return bottom;
			}
		}

		return y + 1;
	}

	/**
	 * The block the sides of something hovering show: of its column from its bottom up to its top, the one nearest the middle that is neither
	 * the air of a room nor a plant or the like. (Until 2026-12-25 the middle one, whatever it was: a watchtower's was air, drawn pink and black.)
	 */
	private static BlockState sideOf(LevelChunk chunk, BlockPos.MutableBlockPos pos, int x, int bottom, int top, int z) {
		int middle = (bottom + top) / 2;

		for (int away = 0; away <= top - bottom; away++) {
			for (int way = -1; way <= 1; way += 2) {
				int y = middle + way * away;

				if (y >= bottom && y < top) {
					BlockState state = chunk.getBlockState(pos.set(x, y, z));

					if (!state.isAir() && state.getFluidState().isEmpty() && !isOnTheGround(state, chunk, pos)) {
						return state;
					}
				}
			}
		}

		return chunk.getBlockState(pos.set(x, top, z));
	}

	/** The block under a column's top, for its sides; the top's own where there is none to see. */
	private static int under(LevelChunk chunk, BlockPos pos, BlockState top) {
		BlockState state = chunk.getBlockState(pos);
		return Block.getId(state.isAir() || !state.getFluidState().isEmpty() ? top : state);
	}

	/** Every tick: sends what players are near, makes chunks never made, and every so often writes summaries out; in every galaxy. */
	public static void tick(MinecraftServer server) {
		if (root == null) {
			return;
		}

		for (Store store : List.copyOf(STORES.values())) {
			tick(server, store);
		}

		if (server.getTickCount() % SAVE_EVERY == 0) {
			save();
		}
	}

	private static void tick(MinecraftServer server, Store store) {
		ServerLevel level = store.level;

		if (server.getTickCount() % EVERY == 0) {
			store.toMake.clear();

			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				if (player.level() == level) {
					long now = player.chunkPosition().pack();
					Long before = store.where.put(player.getUUID(), now);

					if (before == null || Math.max(Math.abs(ChunkPos.getX(before) - ChunkPos.getX(now)), Math.abs(ChunkPos.getZ(before) - ChunkPos.getZ(now))) > 2) {
						store.quietUntil = server.getTickCount() + QUIET;
					}

					send(store, player);
				}
			}
		}

		store.makingNow.values().removeIf(asked -> server.getTickCount() - asked > MAKING_TICKS);
		long tick = server.getAverageTickTimeNanos();
		int most = tick < IDLE_NANOS ? MANY : tick < SPARE_NANOS ? FEW : 0;

		while (store.makingNow.size() < most && !store.toMake.isEmpty() && server.getTickCount() >= store.quietUntil && level.getChunkSource().getPendingTasksCount() < BUSY) {
			long chunk = store.toMake.removeFirst();

			// A ticket of its own, so the chunk is made in the background: asking for it (getChunkFuture) on the server's
			// thread waits there until it is made, holding up the tick by as long (up to 80 ms each, measured 2026-12-19).
			// Once loaded, it is summed up (loaded) and let go of.
			if (store.makingNow.putIfAbsent(chunk, server.getTickCount()) == null) {
				made++;
				level.getChunkSource().addTicketWithRadius(OuterCraft.FAR_GROUND_TICKET, new ChunkPos(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)), 0);
			}
		}
	}

	/**
	 * Sends a player the summaries round them they have not had (nearest first), and notes the chunks
	 * there never made: along their own face, and over its edges along the neighboring faces, the
	 * player's place folded over the edge onto each.
	 */
	private static void send(Store store, ServerPlayer player) {
		Universe universe = UniverseDimension.universe(store.level);
		Frame frame = universe.frameAt(player.getX(), player.getY(), player.getZ());

		if (frame == null || !frame.isFace()) {
			return;
		}

		BodySpec body = frame.body();
		int r = body.halfWidth(), reach = r + PlanetTerrain.of(body).pastEdge() + 16;
		Map<Long, Integer> sent = store.sent.computeIfAbsent(player.getUUID(), id -> new HashMap<>());
		List<Long> chunks = new ArrayList<>();
		List<int[]> summaries = new ArrayList<>();
		gather(store, frame.transform(), player.chunkPosition().x(), player.chunkPosition().z(), REACH, reach, sent, chunks, summaries);
		Vector3d inBody = frame.transform().plotToBody(new Vector3d(player.getX(), player.getY(), player.getZ()), new Vector3d());

		for (CubeFace face : CubeFace.ALL) {
			if (face == frame.face()) {
				continue;
			}

			Vector3d local = face.bodyToLocal().apply(inBody, new Vector3d());
			// How far the player is from the edge this face shares with theirs (as far below its plane as that).
			double away = r - local.y;
			int rings = REACH - (int) Math.ceil(away / 16);

			if (away < 0 || rings <= 0) {
				continue;
			}

			// The player's place folded over the edge: as far past the edge on this face's map as they are short of it on theirs.
			double x = Math.abs(local.x) >= Math.abs(local.z) ? Math.signum(local.x) * (r + away) : local.x;
			double z = Math.abs(local.z) > Math.abs(local.x) ? Math.signum(local.z) * (r + away) : local.z;
			FaceTransform map = body.faceTransform(face);
			gather(store, map, (int) Math.floor((map.originX() + x) / 16), (int) Math.floor((map.originZ() + z) / 16), rings, reach, sent, chunks, summaries);
		}

		for (int from = 0; from < chunks.size(); from += PER_PACKET) {
			int to = Math.min(chunks.size(), from + PER_PACKET);
			long[] keys = chunks.subList(from, to).stream().mapToLong(Long::longValue).toArray();
			ServerPlayNetworking.send(player, new RealGroundPayload(keys, summaries.subList(from, to).toArray(int[][]::new)));
		}
	}

	/**
	 * Adds the summaries of a face's chunks in rings round one, nearest first, that a player has not had
	 * (up to {@link #SENDS} in all), and notes those never made.
	 *
	 * @param reach how far from the face's middle its map's chunks are
	 */
	private static void gather(Store store, FaceTransform face, int centerX, int centerZ, int rings, int reach, Map<Long, Integer> sent, List<Long> chunks,
			List<int[]> summaries) {
		for (int ring = 0; ring <= rings && chunks.size() < SENDS; ring++) {
			for (int dx = -ring; dx <= ring; dx++) {
				for (int dz = -ring; dz <= ring; dz++) {
					if (Math.max(Math.abs(dx), Math.abs(dz)) != ring || chunks.size() >= SENDS) {
						continue;
					}

					int cx = centerX + dx, cz = centerZ + dz;

					// Only the face's own map.
					if (Math.abs(cx * 16 + 8 - face.originX()) > reach || Math.abs(cz * 16 + 8 - face.originZ()) > reach) {
						continue;
					}

					long key = ChunkPos.pack(cx, cz);
					int[] summary = store.regions.now(key);

					if (summary == null) {
						// (What is on disk there is read first: it is sent the next time.)
						if (store.regions.ready(key) && !store.makingNow.containsKey(key) && !store.toMake.contains(key) && store.toMake.size() < 4 * MANY) {
							store.toMake.add(key);
						}

						continue;
					}

					int version = store.versions.getOrDefault(key, 0);
					Integer had = sent.get(key);

					if (had == null || had != version) {
						sent.put(key, version);
						chunks.add(key);
						summaries.add(summary);
					}
				}
			}
		}
	}

	/** Writes out the summaries changed since they last were, in every galaxy, on a thread of its own. */
	public static void save() {
		for (Store store : STORES.values()) {
			store.regions.save();
		}
	}
}
