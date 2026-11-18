package dev.outercraft.handoff;

import java.util.ArrayList;
import java.util.List;

import org.joml.Vector3d;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraft;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * Server side of moving things between frames: across cube edges, up into or down out of a body's
 * space, and from one body's space to another's. Also burns whatever gets too close to the star.
 */
public final class HandoffService {
	/**
	 * How far the client's claimed position may be from where the server computes it. The server's idea
	 * of a player's position lags the client by a few ticks, so this cannot be tight; in space, where
	 * things move several blocks a tick, it has to be looser still.
	 */
	private static final double PLAYER_TOLERANCE = 6.0, SPACE_TOLERANCE = 24.0;

	private HandoffService() {
	}

	/** A player's client says it has changed frame. Accept it if plausible, otherwise pull the player back. */
	public static void onPlayerHandoff(ServerPlayer player, HandoffPayload payload) {
		ServerLevel level = player.level();

		if (!UniverseDimension.is(level)) {
			return;
		}

		Universe universe = Universe.forSeed(level.getSeed());
		Frame from = universe.frameAt(player.getBlockX(), player.getBlockZ());
		BodySpec toBody = universe.body(payload.toBody());
		Frame to = from == null || toBody == null ? null : Frame.byId(toBody, payload.toFrame());

		if (to != null && plausible(universe, from, to)) {
			Handoff.Result expected = Handoff.compute(universe, from, to, player.getX(), player.getY(), player.getZ(), 0, 0, 0, 0, 0, UniverseClock.time(level));
			double dx = expected.x() - payload.x(), dy = expected.y() - payload.y(), dz = expected.z() - payload.z();
			double tolerance = from.isSpace() || to.isSpace() ? SPACE_TOLERANCE : PLAYER_TOLERANCE;

			if (dx * dx + dy * dy + dz * dz <= tolerance * tolerance) {
				player.absSnapTo(payload.x(), payload.y(), payload.z(), payload.yaw(), payload.pitch());
				player.setYHeadRot(payload.yaw());
				player.setDeltaMovement(payload.vx(), payload.vy(), payload.vz());
				player.resetFallDistance();
				// Movement packets are checked against the last accepted position; start again from here.
				player.connection.resetPosition();
				return;
			}
		}

		OuterCraft.LOGGER.warn("Rejected frame handoff from {}: claimed {} {} {}", player.getPlainTextName(), payload.x(), payload.y(), payload.z());
		player.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
	}

	/**
	 * Neighbouring faces, a face and its own body's space, or a body's space and its parent's or
	 * child's space. Never a face and the one on the far side of the planet.
	 */
	private static boolean plausible(Universe universe, Frame from, Frame to) {
		if (from.body() != to.body()) {
			return from.isSpace() && to.isSpace() && (universe.parent(from.body()) == to.body() || universe.parent(to.body()) == from.body());
		}

		if (from.id() == to.id() || from.body().isStar()) {
			return false;
		}

		return from.isSpace() || to.isSpace() || from.face() != to.face().opposite();
	}

	/**
	 * Once per tick: moves mobs, items and other non-player entities that have left their frame's
	 * region, and sets fire to anything, players included, that is too close to the star.
	 */
	public static void tick(ServerLevel level) {
		if (!UniverseDimension.is(level)) {
			return;
		}

		Universe universe = Universe.forSeed(level.getSeed());
		double t = UniverseClock.time(level);
		List<Runnable> moves = null;

		for (Entity entity : level.getAllEntities()) {
			Frame from = universe.frameAt(entity.getBlockX(), entity.getBlockZ());

			if (from == null) {
				continue;
			}

			if (from.body().isStar()) {
				scorch(level, from.body(), entity);
			}

			// Players move themselves (see onPlayerHandoff); riders follow whatever they ride.
			if (entity instanceof Player || entity.isPassenger() || entity.isVehicle()) {
				continue;
			}

			Frame to = Handoff.target(universe, from, entity.getX(), entity.getY(), entity.getZ(), t);

			if (to.id() == from.id() && to.body() == from.body()) {
				continue;
			}

			Vec3 v = entity.getDeltaMovement();
			Handoff.Result r = Handoff.compute(universe, from, to, entity.getX(), entity.getY(), entity.getZ(), v.x, v.y, v.z, entity.getYRot(), entity.getXRot(), t);

			if (moves == null) {
				moves = new ArrayList<>();
			}

			// Applied after the loop: moving an entity while iterating the entity list is not safe.
			moves.add(() -> {
				entity.snapTo(r.x(), r.y(), r.z(), r.yaw(), 0);
				entity.setYHeadRot(r.yaw());
				entity.setDeltaMovement(r.vx(), r.vy(), r.vz());
				entity.resetFallDistance();
			});
		}

		if (moves != null) {
			moves.forEach(Runnable::run);
		}
	}

	/** Near the star things catch fire; very near, they are burnt up. */
	private static void scorch(ServerLevel level, BodySpec star, Entity entity) {
		double distance = star.spaceTransform().plotToBody(new Vector3d(entity.getX(), entity.getY(), entity.getZ()), new Vector3d()).length();

		if (distance < star.scorchRadius() && !entity.fireImmune()) {
			entity.igniteForTicks(100);

			if (distance < star.burnRadius()) {
				entity.hurtServer(level, level.damageSources().lava(), 20);
			}
		}
	}
}
