package dev.outercraft.environment;

import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;

import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.SystemGenerator;
import dev.outercraft.universe.ThereNow;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Animals come to a world terraformed all the way ({@link Terraforming#welcomesAnimals}): now and then a
 * few sheep, cows, pigs, chickens or rabbits turn up on grass under the open sky some way from a
 * player, until there are {@link #MOST} round them, only while mobs spawn.
 *
 * <p>By Phase 8's rules (Phase 8g) which animals come follows the world: hardy ones to a cold or dry world, mooshrooms to
 * a fungal one; and a hollow world's caverns, green with life under its lifeless crust, have their own, on the grass and
 * moss of their floors.
 */
public final class Herds {
	/** Each player is looked round this often, in ticks. */
	static final int EVERY = 200;
	/** At most this many animals round a player (within {@link #COUNTED} blocks) before no more come. */
	static final int MOST = 8;
	private static final double COUNTED = 64;
	/** They turn up this far from a player, across. */
	private static final double NEAREST = 20, FARTHEST = 44;
	/** Spots tried round a player each time before giving up till the next. */
	private static final int TRIES = 8;
	/** A herd is this many, give or take, within this far of its first. */
	private static final int SMALLEST_HERD = 2, BIGGEST_HERD = 4, SPREAD = 2;
	private static final List<EntityType<? extends Animal>> KINDS = List.of(EntityTypes.SHEEP, EntityTypes.COW, EntityTypes.PIG, EntityTypes.CHICKEN,
			EntityTypes.RABBIT);
	/** Phase 8g: a cold world's animals, a dry world's, a fungal world's, and those of a hollow world's caverns. */
	private static final List<EntityType<? extends Animal>> COLD = List.of(EntityTypes.SHEEP, EntityTypes.RABBIT, EntityTypes.GOAT),
			DRY = List.of(EntityTypes.RABBIT, EntityTypes.LLAMA, EntityTypes.CAMEL, EntityTypes.GOAT), FUNGAL = List.of(EntityTypes.MOOSHROOM),
			BELOW = List.of(EntityTypes.SHEEP, EntityTypes.RABBIT, EntityTypes.CHICKEN, EntityTypes.FROG);
	/** In a hollow world's caverns animals turn up this far from a player, across, and this far above or below. */
	private static final double NEAREST_BELOW = 10, FARTHEST_BELOW = 28;
	private static final int RISE_BELOW = 12;

	/** For tests: how often players are looked round, in ticks. */
	public static volatile int every = EVERY;

	private Herds() {
	}

	/** Once a tick for each level: animals come round players on worlds made breathable. */
	public static void tick(ServerLevel level) {
		if (!UniverseDimension.is(level) || level.getGameTime() % every != 0 || !level.getGameRules().get(GameRules.SPAWN_MOBS)) {
			return;
		}

		boolean byTraits = Universe.layout().rules() >= SystemGenerator.RULES_TRAITS;

		for (ServerPlayer player : level.players()) {
			Frame frame = player.isSpectator() ? null : Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());
			PlanetTraits world = frame == null || !frame.isFace() ? null : PlanetTraits.of(frame.body());
			boolean below = byTraits && world != null && world.has(PlanetTraits.Feature.HOLLOW) && !level.canSeeSky(player.blockPosition());

			if (world == null || !below && !Terraforming.welcomesAnimals(world, Terraforming.progress(frame.body()))
					|| level.getEntitiesOfClass(Animal.class, player.getBoundingBox().inflate(COUNTED)).size() >= MOST) {
				continue;
			}

			List<EntityType<? extends Animal>> kinds = below ? BELOW : byTraits ? kinds(world) : KINDS;

			for (int i = 0; i < TRIES && !comeRound(level, player, frame, kinds, below, level.getRandom()); i++) {
				// Try another spot.
			}
		}
	}

	/** Which animals come to a world by its traits (Phase 8g): hardy ones to a cold or dry world, mooshrooms to a fungal one. */
	static List<EntityType<? extends Animal>> kinds(PlanetTraits world) {
		if (world.has(PlanetTraits.Feature.FUNGAL)) {
			return FUNGAL;
		}

		return world.ice() >= 0.3 ? COLD : world.dryness() >= 0.3 ? DRY : KINDS;
	}

	/**
	 * A herd of one kind on grass somewhere round a player, if the spot tried is grass under the open sky on the same face (or,
	 * {@code below}, grass or moss on a hollow world's cavern floor near the player's height).
	 */
	private static boolean comeRound(ServerLevel level, ServerPlayer player, Frame frame, List<EntityType<? extends Animal>> kinds, boolean below, RandomSource random) {
		double angle = random.nextDouble() * 2 * Math.PI;
		double distance = below ? NEAREST_BELOW + random.nextDouble() * (FARTHEST_BELOW - NEAREST_BELOW) : NEAREST + random.nextDouble() * (FARTHEST - NEAREST);
		int y = player.getBlockY();
		BlockPos at = spotAt(level, frame, player.getX() + Math.cos(angle) * distance, player.getZ() + Math.sin(angle) * distance, below, y);

		if (at == null) {
			return false;
		}

		EntityType<? extends Animal> kind = kinds.get(random.nextInt(kinds.size()));
		int count = SMALLEST_HERD + random.nextInt(BIGGEST_HERD - SMALLEST_HERD + 1);
		kind.spawn(level, at, EntitySpawnReason.NATURAL);

		for (int i = 1; i < count; i++) {
			BlockPos next = spotAt(level, frame, at.getX() + 0.5 + random.nextInt(2 * SPREAD + 1) - SPREAD, at.getZ() + 0.5 + random.nextInt(2 * SPREAD + 1) - SPREAD, below, at.getY());

			if (next != null) {
				kind.spawn(level, next, EntitySpawnReason.NATURAL);
			}
		}

		return true;
	}

	private static BlockPos spotAt(ServerLevel level, Frame frame, double x, double z, boolean below, int y) {
		return below ? floorAt(level, frame, x, z, y) : grassAt(level, frame, x, z);
	}

	/** The place over a hollow world's cavern floor at a column, grass or moss with room over it, within {@link #RISE_BELOW} of a height; else null. */
	private static BlockPos floorAt(ServerLevel level, Frame frame, double x, double z, int y) {
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();

		for (int dy = RISE_BELOW; dy >= -RISE_BELOW; dy--) {
			at.set(x, y + dy, z);

			if (!ThereNow.is(level, at)) {
				return null;
			}

			if (level.getBlockState(at).isAir() && level.getBlockState(at.above()).isAir() && !level.canSeeSky(at)) {
				var floor = level.getBlockState(at.below());
				Frame there = Universe.layout().frameAt(at.getX() + 0.5, at.getY(), at.getZ() + 0.5);

				if ((floor.is(Blocks.GRASS_BLOCK) || floor.is(Blocks.MOSS_BLOCK)) && there != null && there.body().equals(frame.body()) && there.face() == frame.face()) {
					return at.immutable();
				}
			}
		}

		return null;
	}

	/** The place over the ground at a column, if it is loaded, on the same face, grass (or mycelium) and open to the sky; else null. */
	private static BlockPos grassAt(ServerLevel level, Frame frame, double x, double z) {
		BlockPos column = BlockPos.containing(x, 0, z);
		Frame there = Universe.layout().groundFrameAt(x, z);

		if (!ThereNow.is(level, column) || there == null || !there.body().equals(frame.body()) || there.face() != frame.face()) {
			return null;
		}

		BlockPos at = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
		var ground = level.getBlockState(at.below());
		return (ground.is(Blocks.GRASS_BLOCK) || ground.is(Blocks.MYCELIUM)) && level.getBlockState(at).isAir() && level.canSeeSky(at) ? at : null;
	}
}
