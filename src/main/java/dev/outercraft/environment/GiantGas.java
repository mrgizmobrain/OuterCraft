package dev.outercraft.environment;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.squid.Squid;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.AABB;

import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.GiantClouds;

/**
 * The gas of a gas giant, between its lava sea and the top of its deck of cloud, where squid and glow
 * squid swim as they would in water (mixins ask {@link #isIn} where the game asks whether a squid is in
 * water, and it neither falls nor runs out of air there). They come round any player down in it: squid
 * in the upper sky, glow squid in its dark depths over the lava, a few at a time.
 */
public final class GiantGas {
	/** Squid are looked to every this many ticks round each player in the gas. */
	private static final int EVERY = 20;
	/** At most this many round a player (within {@link #COUNTED} blocks) before no more come. */
	private static final int MOST = 8;
	private static final double COUNTED = 64;
	/** They come this far from a player, across, and this far above or below. */
	private static final double NEAREST = 16, FARTHEST = 48, UP_OR_DOWN = 16;
	/** Below this share of the way down the sky (from the deck's base to the sea), glow squid come instead of squid. */
	static final double GLOW_BELOW = 0.5;

	private GiantGas() {
	}

	/** The gas giant whose gas a point is in, or null. */
	private static @Nullable GiantClouds giant(Level level, double x, double y, double z, int[] ly) {
		if (!UniverseDimension.is(level)) {
			return null;
		}

		Frame frame = Universe.layout().frameAt(x, y, z);

		if (frame == null || !frame.isFace() || !PlanetTraits.is(frame.body(), PlanetTraits::giant)) {
			return null;
		}

		GiantClouds clouds = GiantClouds.of(frame.body());
		ly[0] = (int) Math.floor(y) - frame.transform().originY();
		return ly[0] >= clouds.seaTop() + 1 && ly[0] < clouds.deckTop() ? clouds : null;
	}

	/** Whether a point is in a gas giant's gas: on one of its faces, over its lava sea and under the top of its deck. */
	public static boolean isIn(Level level, double x, double y, double z) {
		return giant(level, x, y, z, new int[1]) != null;
	}

	/** Whether a point is in a gas giant's gas under its deck of cloud, where the islands are. */
	public static boolean isUnderClouds(Level level, double x, double y, double z) {
		int[] ly = new int[1];
		GiantClouds clouds = giant(level, x, y, z, ly);
		return clouds != null && ly[0] < clouds.deckBase();
	}

	/** How much faster than in the game's own powder snow anything sinks through a gas giant's deck of cloud. */
	public static final double DECK_SINKING = 3;

	/** Whether a place is on one of a gas giant's faces (where any powder snow is its deck of cloud). */
	public static boolean onGiant(Level level, double x, double z) {
		if (!UniverseDimension.is(level)) {
			return false;
		}

		Frame frame = Universe.layout().groundFrameAt(x, z);
		return frame != null && frame.isFace() && PlanetTraits.is(frame.body(), PlanetTraits::giant);
	}

	/** Once a tick for each level: squid and glow squid come round the players down in a gas giant's gas. */
	public static void tick(ServerLevel level) {
		// As the game's own animals, they come only while mobs spawn.
		if (!UniverseDimension.is(level) || level.getGameTime() % EVERY != 0 || !level.getGameRules().get(GameRules.SPAWN_MOBS)) {
			return;
		}

		for (ServerPlayer player : level.players()) {
			if (player.isSpectator() || !isIn(level, player.getX(), player.getY(), player.getZ())) {
				continue;
			}

			AABB round = player.getBoundingBox().inflate(COUNTED);

			if (level.getEntitiesOfClass(Squid.class, round).size() < MOST) {
				comeRound(level, player, level.getRandom());
			}
		}
	}

	/** One squid (or glow squid) somewhere in the open gas round a player, if a place is found there. */
	private static void comeRound(ServerLevel level, ServerPlayer player, RandomSource random) {
		double angle = random.nextDouble() * 2 * Math.PI, distance = NEAREST + random.nextDouble() * (FARTHEST - NEAREST);
		double x = player.getX() + Math.cos(angle) * distance, z = player.getZ() + Math.sin(angle) * distance;
		double y = player.getY() + (random.nextDouble() * 2 - 1) * UP_OR_DOWN;
		int[] ly = new int[1];
		GiantClouds clouds = giant(level, x, y, z, ly);
		BlockPos at = BlockPos.containing(x, y, z);

		if (clouds == null || ly[0] >= clouds.deckBase() || !level.getBlockState(at).isAir() || !level.getBlockState(at.above()).isAir()) {
			return;
		}

		EntityType<? extends Squid> type = clouds.skyShare(ly[0]) > GLOW_BELOW ? EntityTypes.GLOW_SQUID : EntityTypes.SQUID;
		type.spawn(level, at, EntitySpawnReason.NATURAL);
	}
}
