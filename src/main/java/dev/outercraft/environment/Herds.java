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
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Animals come to a world terraformed all the way ({@link Terraforming#welcomesAnimals}): now and then a
 * few sheep, cows, pigs, chickens or rabbits turn up on grass under the open sky some way from a
 * player, until there are {@link #MOST} round them, only while mobs spawn.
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

	/** For tests: how often players are looked round, in ticks. */
	public static volatile int every = EVERY;

	private Herds() {
	}

	/** Once a tick for each level: animals come round players on worlds made breathable. */
	public static void tick(ServerLevel level) {
		if (!UniverseDimension.is(level) || level.getGameTime() % every != 0 || !level.getGameRules().get(GameRules.SPAWN_MOBS)) {
			return;
		}

		for (ServerPlayer player : level.players()) {
			Frame frame = player.isSpectator() ? null : Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());

			if (frame == null || !frame.isFace() || !Terraforming.welcomesAnimals(PlanetType.of(frame.body()), Terraforming.progress(frame.body()))
					|| level.getEntitiesOfClass(Animal.class, player.getBoundingBox().inflate(COUNTED)).size() >= MOST) {
				continue;
			}

			for (int i = 0; i < TRIES && !comeRound(level, player, frame, level.getRandom()); i++) {
				// Try another spot.
			}
		}
	}

	/** A herd of one kind on grass somewhere round a player, if the spot tried is grass under the open sky on the same face. */
	private static boolean comeRound(ServerLevel level, ServerPlayer player, Frame frame, RandomSource random) {
		double angle = random.nextDouble() * 2 * Math.PI, distance = NEAREST + random.nextDouble() * (FARTHEST - NEAREST);
		BlockPos at = grassAt(level, frame, player.getX() + Math.cos(angle) * distance, player.getZ() + Math.sin(angle) * distance);

		if (at == null) {
			return false;
		}

		EntityType<? extends Animal> kind = KINDS.get(random.nextInt(KINDS.size()));
		int count = SMALLEST_HERD + random.nextInt(BIGGEST_HERD - SMALLEST_HERD + 1);
		kind.spawn(level, at, EntitySpawnReason.NATURAL);

		for (int i = 1; i < count; i++) {
			BlockPos next = grassAt(level, frame, at.getX() + 0.5 + random.nextInt(2 * SPREAD + 1) - SPREAD, at.getZ() + 0.5 + random.nextInt(2 * SPREAD + 1) - SPREAD);

			if (next != null) {
				kind.spawn(level, next, EntitySpawnReason.NATURAL);
			}
		}

		return true;
	}

	/** The place over the ground at a column, if it is loaded, on the same face, grass and open to the sky; else null. */
	private static BlockPos grassAt(ServerLevel level, Frame frame, double x, double z) {
		BlockPos column = BlockPos.containing(x, 0, z);
		Frame there = Universe.layout().groundFrameAt(x, z);

		if (!level.isLoaded(column) || there == null || !there.body().equals(frame.body()) || there.face() != frame.face()) {
			return null;
		}

		BlockPos at = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column);
		return level.getBlockState(at.below()).is(Blocks.GRASS_BLOCK) && level.getBlockState(at).isAir() && level.canSeeSky(at) ? at : null;
	}
}
