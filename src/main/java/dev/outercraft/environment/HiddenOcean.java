package dev.outercraft.environment;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.animal.squid.GlowSquid;
import net.minecraft.world.phys.AABB;

import dev.outercraft.universe.Frame;
import dev.outercraft.universe.PlanetTraits;
import dev.outercraft.universe.PlanetType;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.IcyMoon;

/**
 * The ocean hidden under an icy moon's crust (see {@link IcyMoon}), where glow squid swim in the
 * dark. They come round any player down in it, a few at a time, only while mobs spawn.
 */
public final class HiddenOcean {
	/** Glow squid are looked to every this many ticks round each player in the ocean. */
	private static final int EVERY = 40;
	/** At most this many round a player (within {@link #COUNTED} blocks) before no more come. */
	static final int MOST = 5;
	private static final double COUNTED = 48;
	/** They come this far from a player, across, and this far above or below. */
	private static final double NEAREST = 8, FARTHEST = 24, UP_OR_DOWN = 8;

	private HiddenOcean() {
	}

	/** Whether a place is in an icy moon's hidden ocean: on one of its faces, in water, under its thinnest crust. */
	public static boolean isIn(ServerLevel level, double x, double y, double z) {
		if (!UniverseDimension.is(level)) {
			return false;
		}

		Frame frame = Universe.layout().frameAt(x, y, z);

		if (frame == null || !frame.isFace() || !PlanetTraits.is(frame.body(), w -> w.has(PlanetTraits.Feature.ICY_CRUST))) {
			return false;
		}

		BlockPos at = BlockPos.containing(x, y, z);
		return (int) Math.floor(y) - frame.transform().originY() < frame.body().halfWidth() - IcyMoon.THINNEST && level.getFluidState(at).is(FluidTags.WATER);
	}

	/** Once a tick for each level: glow squid come round the players swimming in an icy moon's ocean. */
	public static void tick(ServerLevel level) {
		if (!UniverseDimension.is(level) || level.getGameTime() % EVERY != 0 || !level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.SPAWN_MOBS)) {
			return;
		}

		for (ServerPlayer player : level.players()) {
			if (player.isSpectator() || !isIn(level, player.getX(), player.getEyeY(), player.getZ())) {
				continue;
			}

			if (level.getEntitiesOfClass(GlowSquid.class, player.getBoundingBox().inflate(COUNTED)).size() < MOST) {
				comeRound(level, player, level.getRandom());
			}
		}
	}

	/** One glow squid somewhere in the water round a player, if a place is found there. */
	private static void comeRound(ServerLevel level, ServerPlayer player, RandomSource random) {
		double angle = random.nextDouble() * 2 * Math.PI, distance = NEAREST + random.nextDouble() * (FARTHEST - NEAREST);
		double x = player.getX() + Math.cos(angle) * distance, z = player.getZ() + Math.sin(angle) * distance;
		double y = player.getY() + (random.nextDouble() * 2 - 1) * UP_OR_DOWN;
		BlockPos at = BlockPos.containing(x, y, z);

		if (!level.isLoaded(at) || !isIn(level, x, y, z) || !level.getFluidState(at.above()).is(FluidTags.WATER)) {
			return;
		}

		EntityTypes.GLOW_SQUID.spawn(level, at, EntitySpawnReason.NATURAL);
	}
}
