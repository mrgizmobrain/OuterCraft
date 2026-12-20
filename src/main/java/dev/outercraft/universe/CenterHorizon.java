package dev.outercraft.universe;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3dc;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

import dev.outercraft.nether.BlackHole;

/**
 * The galaxy's black hole between the stars (Phase 7e, see {@link GalacticCenter}): whoever's middle comes within its
 * singularity's reach dies (as in the Nether, whatever protects them), and anything else is gone; within its horizon
 * there is no way but in (since 2026-12-17; see BlackHole.within). Checked once a tick, on the server.
 */
public final class CenterHorizon {
	private CenterHorizon() {
	}

	/** Moved farther than this in a tick (blocks), one was moved there, not flying. */
	private static final double FASTEST = 50_000;

	public static void tick(MinecraftServer server) {
		// Every galaxy's (Phase 7f).
		for (ServerLevel level : server.getAllLevels()) {
			if (UniverseDimension.is(level)) {
				Universe.within(UniverseDimension.universe(level), () -> {
					tick(level);
					return null;
				});
			}
		}
	}

	private static void tick(ServerLevel level) {
		Interstellar map = Interstellar.of(UniverseDimension.universe(level));
		Vector3dc hole = map.blackHole();
		double horizon = GalacticCenter.SINGULARITY, reach = horizon + 64;
		List<Entity> swallowed = new ArrayList<>();

		for (ServerPlayer player : level.players()) {
			// (Along the whole tick's path: flown fast enough, one could otherwise go in one side and out the other.)
			if (Interstellar.isIn(player.getX(), player.getY(), player.getZ()) && BlackHole.passedWithin(player, hole, horizon, FASTEST)) {
				swallowed.add(player);
			}
		}

		level.getEntities((Entity) null, new AABB(hole.x() - reach, hole.y() - reach, hole.z() - reach, hole.x() + reach, hole.y() + reach, hole.z() + reach),
				entity -> !(entity instanceof ServerPlayer) && BlackHole.passedWithin(entity, hole, horizon, FASTEST))
				.forEach(swallowed::add);
		swallowed.forEach(entity -> BlackHole.swallow(level, entity));
	}
}
