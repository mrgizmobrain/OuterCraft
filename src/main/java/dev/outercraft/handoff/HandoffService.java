package dev.outercraft.handoff;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.network.protocol.game.ClientboundMoveVehiclePacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import org.joml.Vector3d;

import dev.outercraft.OuterCraft;
import dev.outercraft.advancement.Milestones;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.StarHeat;
import dev.outercraft.mixin.ServerGamePacketListenerAccessor;
import dev.outercraft.nether.StarCrossings;
import dev.outercraft.players.RoundPlayers;
import dev.outercraft.round.FlatFaces;
import dev.outercraft.round.RoundPictures;
import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.StarGround;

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

		if (payload.vehicle()) {
			onVehicleHandoff(player, payload);
			return;
		}

		Universe universe = UniverseDimension.universe(level);
		Frame from = universe.frameAt(player.getBlockX(), player.getBlockY(), player.getBlockZ());
		BodySpec toBody = universe.bodyOfNumber(payload.toBody());
		Frame to = from == null || toBody == null ? null : Frame.byId(universe, toBody, payload.toFrame());

		if (to != null && Handoff.plausible(universe, from, to)) {
			Handoff.Result expected = Handoff.compute(universe, from, to, player.getX(), player.getY(), player.getZ(), 0, 0, 0, 0, 0, UniverseClock.time(level));
			double dx = expected.x() - payload.x(), dy = expected.y() - payload.y(), dz = expected.z() - payload.z();
			// The server's idea of where a fast player is lags further behind the faster they go.
			double speed = Math.max(new Vec3(payload.vx(), payload.vy(), payload.vz()).length(), player.getKnownMovement().length());
			double tolerance = (from.isSpace() || to.isSpace() ? SPACE_TOLERANCE : PLAYER_TOLERANCE) + LAG_TICKS * speed;

			if (dx * dx + dy * dy + dz * dz <= tolerance * tolerance || overRound(player, player, from, to, payload, tolerance)) {
				player.absSnapTo(payload.x(), payload.y(), payload.z(), payload.yaw(), payload.pitch());
				player.setYHeadRot(payload.yaw());
				player.setDeltaMovement(payload.vx(), payload.vy(), payload.vz());
				player.resetFallDistance();
				reenter(player, from, to, new Vec3(payload.vx(), payload.vy(), payload.vz()));
				// Crouching or crawling, if that is what the client found fits there.
				CrossingFit.fitPose(player);
				// Movement packets are checked against the last accepted position; start again from here.
				player.connection.resetPosition();
				Milestones.crossed(player, from, to);
				return;
			}
		}

		OuterCraft.LOGGER.warn("Rejected frame handoff from {}: claimed {} {} {}", player.getPlainTextName(), payload.x(), payload.y(), payload.z());
		player.connection.teleport(player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot());
	}

	/** Whether a player who has planets drawn as balls has gone over an edge as it looks to them: level, with none of the room over it on the way ({@link FlatFaces}). */
	private static boolean overRound(ServerPlayer player, Entity mover, Frame from, Frame to, HandoffPayload payload, double tolerance) {
		if (!RoundPlayers.wants(player) || !from.isFace() || !to.isFace() || from.body() != to.body()) {
			return false;
		}

		Vector3d at = new Vector3d(mover.getX() - from.transform().originX(), mover.getY() - from.transform().originY(), mover.getZ() - from.transform().originZ());
		FlatFaces faces = RoundPictures.flat(from.body(), from.face(), at);
		faces.from(to.face()).fromFlat(faces.over(to.face(), faces.toFlat(at, at), at), at);
		return at.distance(payload.x() - to.transform().originX(), payload.y() - to.transform().originY(), payload.z() - to.transform().originZ()) <= tolerance;
	}

	/**
	 * A player's client says the vehicle they steer has changed frame (a boat over a cube edge): moved,
	 * with everyone on it, if plausible, as a player on their own is; otherwise put back.
	 */
	private static void onVehicleHandoff(ServerPlayer player, HandoffPayload payload) {
		ServerLevel level = player.level();
		Entity vehicle = player.getRootVehicle();

		if (vehicle == player || vehicle.getControllingPassenger() != player) {
			return;
		}

		Universe universe = UniverseDimension.universe(level);
		Frame from = universe.frameAt(vehicle.getBlockX(), vehicle.getBlockY(), vehicle.getBlockZ());
		BodySpec toBody = universe.bodyOfNumber(payload.toBody());
		Frame to = from == null || toBody == null ? null : Frame.byId(universe, toBody, payload.toFrame());

		if (to != null && Handoff.plausible(universe, from, to)) {
			Handoff.Result expected = Handoff.compute(universe, from, to, vehicle.getX(), vehicle.getY(), vehicle.getZ(), 0, 0, 0, 0, 0, UniverseClock.time(level));
			double dx = expected.x() - payload.x(), dy = expected.y() - payload.y(), dz = expected.z() - payload.z();
			double speed = Math.max(new Vec3(payload.vx(), payload.vy(), payload.vz()).length(), vehicle.getDeltaMovement().length());
			double tolerance = (from.isSpace() || to.isSpace() ? SPACE_TOLERANCE : PLAYER_TOLERANCE) + LAG_TICKS * speed;

			if (dx * dx + dy * dy + dz * dz <= tolerance * tolerance || overRound(player, vehicle, from, to, payload, tolerance)) {
				vehicle.absSnapTo(payload.x(), payload.y(), payload.z(), payload.vehicleYaw(), vehicle.getXRot());
				vehicle.setDeltaMovement(payload.vx(), payload.vy(), payload.vz());
				vehicle.resetFallDistance();

				for (Entity rider : vehicle.getIndirectPassengers()) {
					rider.getVehicle().positionRider(rider);
					rider.resetFallDistance();

					if (rider instanceof ServerPlayer aboard) {
						Milestones.crossed(aboard, from, to);
					}
				}

				player.setYRot(payload.yaw());
				player.setXRot(payload.pitch());
				player.setYHeadRot(payload.yaw());
				level.getChunkSource().move(player);
				// The client's moves of the vehicle are checked against where it last was; start again from here.
				var check = (ServerGamePacketListenerAccessor) player.connection;
				check.outercraft$setVehicleFirstGoodX(vehicle.getX());
				check.outercraft$setVehicleFirstGoodY(vehicle.getY());
				check.outercraft$setVehicleFirstGoodZ(vehicle.getZ());
				check.outercraft$setVehicleLastGoodX(vehicle.getX());
				check.outercraft$setVehicleLastGoodY(vehicle.getY());
				check.outercraft$setVehicleLastGoodZ(vehicle.getZ());
				player.connection.resetPosition();
				return;
			}
		}

		OuterCraft.LOGGER.warn("Rejected vehicle handoff from {}: claimed {} {} {}", player.getPlainTextName(), payload.x(), payload.y(), payload.z());
		player.connection.send(ClientboundMoveVehiclePacket.fromEntity(vehicle));
	}

	/**
	 * Once per tick: moves mobs, items and other non-player entities that have left their frame's
	 * region, and sets fire to anything, players included, that is too close to the star.
	 */
	public static void tick(ServerLevel level) {
		if (!UniverseDimension.is(level)) {
			return;
		}

		Universe universe = UniverseDimension.universe(level);
		double t = UniverseClock.time(level);
		List<Runnable> moves = null;

		// A copy: the star's heat can kill what it burns, and what dies leaves the list (and its drops join it) as it
		// is gone through.
		List<Entity> all = new ArrayList<>();
		level.getAllEntities().forEach(all::add);

		for (Entity entity : all) {
			if (entity == null || entity.isRemoved()) {
				continue;
			}

			Frame from = universe.frameAt(entity.getBlockX(), entity.getBlockY(), entity.getBlockZ());

			if (from == null) {
				continue;
			}

			// In the star's own space or on its ground (its orbiting plots are well clear of its heat).
			if (from.body().isStar() && !from.isPlot()) {
				StarHeat.tick(level, from, entity);

				// Down through its sea: out of its gateway in the Nether (Phase 7d). Only players: its striders and magma cubes
				// swim in it, and would end up in the Nether.
				if (entity instanceof Player && from.isFace() && entity.getY() < StarGround.SEA - StarGround.DIVE && !entity.isPassenger()) {
					if (moves == null) {
						moves = new ArrayList<>();
					}

					BodySpec star = from.body();
					moves.add(() -> StarCrossings.toNether(entity, star));
					continue;
				}
			}

			// Players move themselves (see onPlayerHandoff); riders follow whatever they ride.
			if (entity instanceof Player || entity.isPassenger() || entity.isVehicle()) {
				continue;
			}

			// What a player has thrown who has the planet drawn as a ball goes over its edges as it looks to them.
			Handoff.Result thrown = RoundThrow.after(from, entity);

			if (thrown != null) {
				entity.needsSync = true;

				if (thrown.to().equals(from)) {
					entity.setPos(thrown.x(), thrown.y(), thrown.z());
					continue;
				}
			}

			Vec3 v = entity.getDeltaMovement();
			Handoff.Arrival arrival = Handoff.arrive(universe, from, entity.xo, entity.yo, entity.zo, entity.getX(), entity.getY(), entity.getZ(), v.length(), t);
			Frame to = thrown != null ? thrown.to() : arrival.to();

			if (to.id() == from.id() && to.body() == from.body()
					|| thrown == null && from.isFace() && to.isFace() && Footing.liesByAPlayer(level, universe, from, to.face(), entity)) {
				continue;
			}

			Handoff.Result r = thrown != null ? thrown
					: Handoff.compute(universe, from, to, arrival.x(), arrival.y(), arrival.z(), v.x, v.y, v.z, entity.getYRot(), entity.getXRot(), t);

			if (moves == null) {
				moves = new ArrayList<>();
			}

			// Applied after the loop: moving an entity while iterating the entity list is not safe.
			moves.add(() -> {
				entity.snapTo(r.x(), r.y(), r.z(), r.yaw(), thrown != null ? r.pitch() : 0);
				entity.setYHeadRot(r.yaw());
				entity.setDeltaMovement(r.vx(), r.vy(), r.vz());
				entity.resetFallDistance();
				reenter(entity, from, to, new Vec3(r.vx(), r.vy(), r.vz()));
			});
		}

		if (moves != null) {
			moves.forEach(Runnable::run);
		}
	}

	/** Ticks of a fast player's movement the server's idea of where they are may lag behind. */
	private static final double LAG_TICKS = 3;

	/**
	 * Coming down out of space into a body with air faster than a rocket could take you under the
	 * ceiling, the air sets you burning: re-entry (see {@link SpacePhysics#reentryFireTicks}).
	 *
	 * @param velocity in the face's map after the crossing, so relative to the turning ground
	 */
	private static void reenter(Entity entity, Frame from, Frame to, Vec3 velocity) {
		if (!from.isSpace() || !to.isFace() || !LocalAir.hasAir(to.body()) || entity.fireImmune()) {
			return;
		}

		int ticks = SpacePhysics.reentryFireTicks(velocity.length(), SpacePhysics.maxRocketSpeed());

		if (ticks > 0) {
			entity.igniteForTicks(ticks);
		}
	}
}
