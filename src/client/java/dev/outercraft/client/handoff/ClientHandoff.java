package dev.outercraft.client.handoff;

import org.joml.Matrix3d;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.WorldMemory;
import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.render.ClientSky;
import dev.outercraft.client.render.DistantBodies;
import dev.outercraft.client.render.PackTargets;
import dev.outercraft.client.round.RoundDeep;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.client.round.RoundWalk;
import dev.outercraft.client.view.CameraRoll;
import dev.outercraft.client.view.PlayerOrientation;
import dev.outercraft.handoff.CrossingFit;
import dev.outercraft.handoff.Footing;
import dev.outercraft.handoff.Handoff;
import dev.outercraft.handoff.HandoffPayload;
import dev.outercraft.handoff.Room;
import dev.outercraft.math.CubeFace;
import dev.outercraft.physics.EdgeClimbing;
import dev.outercraft.physics.Orientation;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * Client side of changing frame: crossing a cube edge, passing through the ceiling into or out of
 * space, or drifting into or out of one of the asteroid belt's clusters. The client notices the crossing itself and moves its own player at once (position, speed,
 * view, chunk storage), then tells the server, which checks the claim. Waiting for the server
 * instead would mean a visible stutter.
 *
 * <p>What happens to the view depends on where the crossing is:
 * <ul>
 * <li>Near the ground the player is upright before and after, and "upright" turns a quarter turn.
 * Their yaw and pitch are recalculated to keep them looking the same way, and a short camera roll
 * hides the change of "up".</li>
 * <li>High up or in space, the player's own "up" is already pointing away from the planet, the same
 * physical direction on both sides. Their tilt is simply re-expressed in the new map's axes and
 * nothing visible happens at all.</li>
 * </ul>
 */
public final class ClientHandoff {
	private static final float RADIANS = (float) (Math.PI / 180.0);

	/** For tests: how long re-sorting the client's chunks took at the last crossing. */
	public static volatile long lastChunkReorganizeNanos, lastCrossingMillis;
	/** For tests: how long the last crossing took in all, working out where to put the player, and turning and fitting them. */
	public static volatile long lastCrossingNanos, lastCrossingPlaceNanos, lastCrossingFitNanos;

	static {
		WorldMemory.ofClient(() -> {
			switchedTo = null;
			cameBack = false;
		});
	}

	private ClientHandoff() {
	}

	/** Called at the end of every client tick, after the player has moved. */
	public static void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;
		ClientLevel level = minecraft.level;

		// Not before the server has said which universe this is: the last world's, of another size, may still be current.
		if (player == null || level == null || !UniverseDimension.is(level) || !DistantBodies.knowsUniverse()) {
			return;
		}

		if (player.isPassenger()) {
			vehicleTick(player, level);
			return;
		}

		Universe universe = ClientSystem.current();
		Frame from = universe.frameAt(player.getBlockX(), player.getBlockY(), player.getBlockZ());

		if (from == null) {
			return;
		}

		RoundDeep.tick(player, level, from);
		boolean round = from.equals(RoundWalk.on(player));

		if (round) {
			RoundWalk.Over over = RoundWalk.over(player, from);
			round = over == null || !RoundDeep.begins(player, from);

			if (over != null && round) {
				overRound(player, level, from, over);
				return;
			}
		}

		double t = UniverseClock.time(level);
		Vec3 v = player.getDeltaMovement();
		// Fast through space, the crossing is wherever on this tick's path it happened, not where the tick ended.
		Handoff.Arrival arrival = Handoff.arrive(universe, from, player.xo, player.yo, player.zo, player.getX(), player.getY(), player.getZ(), v.length(), t);
		Frame to = arrival.to();

		CrossingFit.Placement room = null;
		boolean stays = to.id() == from.id() && to.body() == from.body() || round && to.isFace();

		if (!stays) {
			boolean sticks = sticks(player, level, universe, from, to, arrival);
			room = sticks || underground ? room(player, level, universe, from, to, arrival) : null;
			stays = sticks && room == null;
			stuck += stays ? 1 : 0;
		}

		if (stays) {
			if (!rehearsed && from.isFace() && !round) {
				rehearse(player, universe, from, t);
			}

			return;
		}

		long began = System.nanoTime();
		float oldYaw = player.getYRot(), oldPitch = player.getXRot(), walkedYaw = PlayerOrientation.walkingYaw(player);
		Handoff.Result r = Handoff.compute(universe, from, to, arrival.x(), arrival.y(), arrival.z(), v.x, v.y, v.z, oldYaw, oldPitch, t);
		CrossingFit.Placement placement = null;

		if (from.isFace() && to.isFace() && from.body() == to.body() && !player.isSpectator()) {
			placement = room != null ? room : faceCrossing(player, to, r);

			if (placement == null) {
				return;
			}
		}

		// Between faces a quarter turn; between a face and space, however far the body has turned by now.
		Matrix3d turned = Handoff.turn(from, to, t, new Matrix3d());
		Quaternionf turn = new Quaternionf().setFromNormalized(ClientSky.toFloat(turned));
		// Where the tick began, from where the crossing is, turned into the new map (see below).
		Vector3d sinceStart = turned.transform(new Vector3d(arrival.x() - player.xo, arrival.y() - player.yo, arrival.z() - player.zo));
		tellPacks(from, to, turned, new Vector3d(arrival.x(), arrival.y(), arrival.z()), new Vector3d(r.x(), r.y(), r.z()));
		Vector3f upThere = Orientation.targetUp(to, r.x(), r.y(), r.z(), player.onGround(), new Vector3f());
		// Over an edge the view is kept exactly as it is, walking or flying (see PlayerOrientation.held).
		boolean holds = PlayerOrientation.isUpright() && upThere.y > 0.99999f && from.isFace() && to.isFace() && from.body() == to.body() && !player.isPassenger();
		boolean upright = PlayerOrientation.isUpright() && upThere.y > 0.99999f && !holds;
		float yaw = upright ? r.yaw() : oldYaw, pitch = upright ? r.pitch() : oldPitch;
		Float wall = null;

		long placed = System.nanoTime();

		// Taking hold of a ladder or vine over the edge: face the wall it hangs on, so that walking on
		// climbs it, whichever way the quarter turn left the view. (The camera roll smooths this too.)
		if (upright && placement != null) {
			wall = EdgeClimbing.wallYaw(level, placement.position().x, placement.position().y, placement.position().z);

			if (wall != null) {
				yaw = wall;
			}
		}

		player.snapTo(r.x(), r.y(), r.z(), yaw, pitch);
		player.setDeltaMovement(r.vx(), r.vy(), r.vz());
		// And where the tick began, carried over with it, so the camera goes on from there through this tick's frames
		// as it would have: snapped there, it stood still for a tick and then went on at once, a jump (2026-12-20: "when
		// crossing an edge the camera position seems to jump a bit").
		player.xo = r.x() - sinceStart.x;
		player.yo = r.y() - sinceStart.y;
		player.zo = r.z() - sinceStart.z;

		if (upright) {
			player.setYHeadRot(yaw);
			player.setYBodyRot(yaw);
			player.yBob = player.yBobO = yaw;
			player.xBob = player.xBobO = pitch;

			CameraRoll.start(turn.mul(cameraOrientation(oldYaw, oldPitch), new Quaternionf()).mul(cameraOrientation(yaw, pitch).invert()), turn.transform(new Vector3f(0, 1, 0)));
		} else {
			boolean wasHeld = PlayerOrientation.heldOverEdge();
			PlayerOrientation.changeFrame(turn);

			if (holds || wasHeld) {
				// The way they were walking, folded over the edge, is the way the movement keys go from now on.
				Vector3d onward = Handoff.fold(from, to, Handoff.lookVector(walkedYaw, 0), new Vector3d());
				PlayerOrientation.holdOverEdge(Handoff.yawOf(onward), yaw);
			}
		}

		// The player's box has just pivoted about their feet; if that put it inside a block, crouch, crawl
		// or nudge them as found above.
		if (placement != null) {
			CrossingFit.apply(player, placement);
		} else if (!to.isSpace() && !player.isSpectator()) {
			CrossingFit.Placement found = CrossingFit.find(player, player.position());

			if (found != null) {
				CrossingFit.apply(player, found);
			}
		}

		// Same thing the server will tell us shortly; doing it now keeps the new surroundings loaded.
		lastCrossingMillis = System.currentTimeMillis();
		long reorganizeStart = System.nanoTime();
		lastCrossingFitNanos = reorganizeStart - placed;
		lastCrossingPlaceNanos = placed - began;
		level.getChunkSource().updateViewCenter(player.chunkPosition().x(), player.chunkPosition().z());
		lastChunkReorganizeNanos = System.nanoTime() - reorganizeStart;

		ClientPlayNetworking.send(new HandoffPayload(to.body().number(), to.id(), player.getX(), player.getY(), player.getZ(), r.vx(), r.vy(), r.vz(), yaw, pitch));
		lastCrossingNanos = System.nanoTime() - began;

		if (from.body() != to.body()) {
			announceGravity(universe, player, from.body(), to.body());
		} else if (from.isPlot() != to.isPlot()) {
			Component notice = to.isPlot()
					? Component.translatable(to.isWeightless() ? "outercraft.plot.enter" : "outercraft.plot.enter.plain", to.plot().name())
					: Component.translatable("outercraft.plot.leave", from.plot().name());
			announce(player, notice);
		}
	}

	/** Tells shader packs how the one map lies against the other, for the last picture that they take into the next. (On a planet drawn as a ball RoundView does, from frame to frame.) */
	private static void tellPacks(Frame from, Frame to, Matrix3d turned, Vector3d here, Vector3d there) {
		if (!RoundView.goesOn(from, to)) {
			PackTargets.mapChanged.changed(turned, here, there);
		}
	}

	/** Over an edge of a planet drawn as a ball: on as if there were none (see {@link RoundWalk}). */
	private static void overRound(LocalPlayer player, ClientLevel level, Frame from, RoundWalk.Over over) {
		long began = System.nanoTime();
		Vec3 v = RoundWalk.turn(over.turn(), player.getDeltaMovement());
		goOver(player, over);
		player.setDeltaMovement(v);
		PlayerOrientation.goOver(player, RoundWalk.forView(over.turn()), over.level());

		if (!over.walked() && !player.isSpectator()) {
			CrossingFit.Placement found = CrossingFit.find(player, player.position());

			if (found != null) {
				CrossingFit.apply(player, found);
			}
		}

		lastCrossingMillis = System.currentTimeMillis();
		long reorganizeStart = System.nanoTime();
		level.getChunkSource().updateViewCenter(player.chunkPosition().x(), player.chunkPosition().z());
		lastChunkReorganizeNanos = System.nanoTime() - reorganizeStart;
		ClientPlayNetworking.send(new HandoffPayload(from.body().number(), over.to().id(), player.getX(), player.getY(), player.getZ(), v.x, v.y, v.z, player.getYRot(), player.getXRot()));
		lastCrossingNanos = System.nanoTime() - began;
	}

	/** Puts something in the map it has gone over into, where its tick began too, so that it is seen going on. */
	private static void goOver(Entity entity, RoundWalk.Over over) {
		entity.setPos(over.at());
		entity.xo = entity.xOld = over.from().x;
		entity.yo = entity.yOld = over.from().y;
		entity.zo = entity.zOld = over.from().z;
	}

	/** Whether a crossing has been gone through already, for real or not (see {@link #rehearse}). */
	private static boolean rehearsed;
	/** How near a boundary, in blocks, one is gone through beforehand. */
	private static final double REHEARSE_WITHIN = 12;

	/**
	 * The first time a player comes near an edge, working out a crossing there is gone through once, for nothing: its code is
	 * then loaded, which made the first crossing of a game six milliseconds longer than the next, in the one frame where
	 * everything else about it happens too.
	 */
	private static void rehearse(LocalPlayer player, Universe universe, Frame from, double t) {
		CubeFace nearest = nearestFace(from, player.position());

		if (Handoff.pastBoundary(from, nearest, player.getX(), player.getY(), player.getZ()) > -REHEARSE_WITHIN) {
			rehearsed = true;
			Frame to = from.body().frame(nearest);
			faceCrossing(player, to, Handoff.compute(universe, from, to, player.getX(), player.getY(), player.getZ(), 0, 0, 0, player.getYRot(), player.getXRot(), t));
			Handoff.fold(from, to, Handoff.lookVector(player.getYRot(), 0), new Vector3d());
		}
	}

	/** The face next to the one a player is on whose boundary they are nearest. */
	private static CubeFace nearestFace(Frame from, Vec3 at) {
		Vector3d body = from.transform().plotToBody(new Vector3d(at.x, at.y, at.z), new Vector3d());
		CubeFace nearest = null;

		for (CubeFace face : CubeFace.ALL) {
			if (face.axis() != from.face().axis() && (nearest == null || face.sign() * body.get(face.axis()) > nearest.sign() * body.get(nearest.axis()))) {
				nearest = face;
			}
		}

		return nearest;
	}

	/** How far past a boundary the feet are taken to be, to see whether the floor goes on there: a player's whole width over it. */
	private static final double WHOLLY_PAST = 0.4;

	/**
	 * Near a boundary with another face: whether the floor goes on past it (a bridge, the hillside of the neighboring face), so
	 * that someone walking on keeps the gravity of the face they are on (see {@link #sticks}).
	 */
	public static boolean floorGoesOn(LocalPlayer player, Frame from) {
		if (player.isSpectator() || PlayerOrientation.flying(player) || player.isInWater() || player.onClimbable()) {
			return false;
		}

		CubeFace past = nearestFace(from, player.position());
		double on = Math.max(0, WHOLLY_PAST - Handoff.pastBoundary(from, past, player.getX(), player.getY(), player.getZ()));
		Vector3d way = from.transform().directionToPlot(new Vector3d(past.normalX(), past.normalY(), past.normalZ()), new Vector3d()).mul(on);
		return Footing.floorBelow(player, player.level(), ClientSystem.current(), player.getBoundingBox().move(way.x, way.y, way.z), Footing.LANDING);
	}

	/**
	 * Sticky frames (see {@link Handoff#STICKY_LIMIT}): whether a player past the boundary with a neighboring
	 * face keeps the gravity of the face they are on for now, because they stand on something there, or are
	 * about to land on something just below (jumping, stepping down), and are not too far past it. Not
	 * flying, swimming or climbing, where nothing is underfoot to keep to.
	 *
	 * <p>Underground (see {@link Footing}) they keep it however far they go, on their feet, in water or flying: the rooms someone
	 * digs down there are not to turn over, but where there is room on the other side ({@link #room}).
	 */
	private static boolean sticks(LocalPlayer player, ClientLevel level, Universe universe, Frame from, Frame to, Handoff.Arrival arrival) {
		underground = false;

		if (!from.isFace() || !to.isFace() || from.body() != to.body() || player.isSpectator()) {
			return false;
		}

		underground = Footing.underground(level, from, to.face(), arrival.x(), arrival.y(), arrival.z());
		boolean floats = PlayerOrientation.flying(player) || player.isInWater();

		if (!underground && (floats || player.onClimbable() || Handoff.pastBoundary(from, to.face(), arrival.x(), arrival.y(), arrival.z()) >= Handoff.STICKY_LIMIT)) {
			return false;
		}

		// A ladder or vine on the far side, within reach (it is in that face's map, so climbing it is that face's
		// gravity): taken hold of as before, not walked over (a ladder up a pillar from the edge lay underfoot as a floor).
		Handoff.Result there = Handoff.compute(from, to, arrival.x(), arrival.y(), arrival.z(), 0, 0, 0, 0, 0);

		// (Underground it is climbed as it hangs, by the gravity they came with: see Footing.climbs.)
		if (!underground && EdgeClimbing.near(level, there.x(), there.y(), there.z())) {
			return false;
		}

		if (floats || player.onGround() || player.onClimbable() || Footing.floorBelow(player, level, universe, player.getBoundingBox(), underground ? Footing.LANDING_UNDERGROUND : Footing.LANDING)) {
			return true;
		}

		return false;
	}

	/** Whether the player was found to be underground, this tick, past a boundary (see {@link Footing#underground}). */
	private static boolean underground;
	/** Where a player was last looked at for having room on the other side, and when: again only somewhere else, or a while later, for what they may have dug. */
	private static BlockPos lookedAt = BlockPos.ZERO;
	private static int lookedTick;
	private static final int LOOK_AGAIN = 10;
	/** Where they last switched sides for that, in the body's coordinates, to which face, and when. */
	private static final Vector3d switchedAt = new Vector3d();
	private static @Nullable CubeFace switchedTo;
	private static int switchedTick;
	/** Whether they came back over the boundary soon after that (within so many ticks and blocks), mostly by falling: then they go on that way as they were, for as long and as far as this. */
	private static boolean cameBack;
	private static final int SOON = 200, KEEPS_FOR = 1200;
	private static final double KEEPS_WITHIN = 12;

	/**
	 * Where a player past a boundary goes on the other side, for whom there is room there ({@link Room}): from their feet on this side's floor, or
	 * caught by it out of a fall. Or on a ladder that goes up that way. Null if they stay.
	 */
	private static CrossingFit.@Nullable Placement room(LocalPlayer player, ClientLevel level, Universe universe, Frame from, Frame to, Handoff.Arrival arrival) {
		Handoff.Result r = Handoff.compute(from, to, arrival.x(), arrival.y(), arrival.z(), 0, 0, 0, 0, 0);
		Vec3 there = new Vec3(r.x(), r.y(), r.z());

		if (underground && EdgeClimbing.runsUp(level, there) && !EdgeClimbing.runsUp(level, player.position())) {
			return CrossingFit.find(player, there, Pose.STANDING, true);
		}

		if (player.onClimbable()) {
			return null;
		}

		boolean floats = PlayerOrientation.flying(player) || player.isInWater(), falls = !floats && !player.onGround();
		Vector3d at = from.transform().plotToBody(new Vector3d(arrival.x(), arrival.y(), arrival.z()), new Vector3d());

		if (falls) {
			// (Not on a jump or down a ledge.)
			if (!underground || Footing.floorBelow(player, level, universe, player.getBoundingBox(), Footing.LANDING_UNDERGROUND)) {
				return null;
			}
		} else {
			BlockPos feet = player.blockPosition();

			if (feet.equals(lookedAt) && Math.abs(player.tickCount - lookedTick) < LOOK_AGAIN) {
				return null;
			}

			lookedAt = feet;
			lookedTick = player.tickCount;

			if (cameBack && to.face() == switchedTo && Math.abs(player.tickCount - switchedTick) < KEEPS_FOR && at.distance(switchedAt) < KEEPS_WITHIN) {
				return null;
			}
		}

		CrossingFit.Placement room = Room.there(player, from, to, there, 0, falls);

		if (room != null && from.face() == switchedTo && Math.abs(player.tickCount - switchedTick) < SOON && at.distance(switchedAt) < KEEPS_WITHIN) {
			cameBack = true;
		} else if (room != null && !falls) {
			cameBack = false;
			switchedTo = to.face();
			switchedTick = player.tickCount;
			switchedAt.set(at);
		}

		return room;
	}

	/** For tests: how many ticks a player past a boundary has kept their face's gravity (see {@link #sticks}). */
	public static volatile int stuck;

	/**
	 * Riding something the player steers (a boat), it is the vehicle that crosses, with everyone on it:
	 * moved here at once, the player's view turned with the quarter turn as on foot, then the server
	 * told. Riding something steered by someone else (or no one), their client or the server moves it.
	 */
	private static void vehicleTick(LocalPlayer player, ClientLevel level) {
		Entity vehicle = player.getRootVehicle();

		if (vehicle == player || vehicle.getControllingPassenger() != player) {
			return;
		}

		Universe universe = ClientSystem.current();
		Frame from = universe.frameAt(vehicle.getBlockX(), vehicle.getBlockY(), vehicle.getBlockZ());

		if (from == null) {
			return;
		}

		RoundDeep.tick(player, level, from);

		if (from.equals(RoundWalk.on(vehicle))) {
			RoundWalk.Over over = RoundWalk.over(vehicle, from);

			if (over != null) {
				overRound(player, vehicle, level, from, over);
				return;
			}
		}

		double t = UniverseClock.time(level);
		Vec3 v = vehicle.getDeltaMovement();
		Handoff.Arrival arrival = Handoff.arrive(universe, from, vehicle.xo, vehicle.yo, vehicle.zo, vehicle.getX(), vehicle.getY(), vehicle.getZ(), v.length(), t);
		Frame to = arrival.to();

		if (to.id() == from.id() && to.body() == from.body() || to.isFace() && from.equals(RoundWalk.on(vehicle))) {
			return;
		}

		CrossingFit.Placement room = null;

		// A horse in a tunnel keeps to its floor, as on foot, until there is room on the other side. (Not a boat: past the boundary there is no water for it.)
		if (vehicle instanceof LivingEntity && from.isFace() && to.isFace() && from.body() == to.body() && Footing.underground(level, from, to.face(), arrival.x(), arrival.y(), arrival.z())) {
			boolean falls = !vehicle.onGround() && !Footing.floorBelow(vehicle, level, universe, vehicle.getBoundingBox(), Footing.LANDING_UNDERGROUND);
			Handoff.Result there = Handoff.compute(from, to, arrival.x(), arrival.y(), arrival.z(), 0, 0, 0, 0, 0);
			room = Room.there(vehicle, from, to, new Vec3(there.x(), there.y(), there.z()), player.getBbHeight() / 2, falls);

			if (room == null) {
				return;
			}
		}

		// Over a cube edge the vehicle stays upright on the ground, so its heading and speed are folded
		// over the edge, not turned with the quarter turn (which would point going across it straight
		// down, leaving only the way along it); an upright rider's view is folded with it.
		boolean overAnEdge = from.isFace() && to.isFace() && from.body() == to.body();
		Handoff.Result r = overAnEdge ? Handoff.computeUpright(from, to, arrival.x(), arrival.y(), arrival.z(), v.x, v.y, v.z, vehicle.getYRot(), vehicle.getXRot())
				: Handoff.compute(universe, from, to, arrival.x(), arrival.y(), arrival.z(), v.x, v.y, v.z, vehicle.getYRot(), vehicle.getXRot(), t);
		float oldYaw = player.getYRot(), oldPitch = player.getXRot();
		Handoff.Result look = overAnEdge ? Handoff.computeUpright(from, to, player.getX(), player.getY(), player.getZ(), 0, 0, 0, oldYaw, oldPitch)
				: Handoff.compute(universe, from, to, player.getX(), player.getY(), player.getZ(), 0, 0, 0, oldYaw, oldPitch, t);
		Matrix3d turned = Handoff.turn(from, to, t, new Matrix3d());
		Quaternionf turn = new Quaternionf().setFromNormalized(ClientSky.toFloat(turned));
		// (Where the vehicle is: over an edge only its heading is folded, its place goes over as anything's does.)
		tellPacks(from, to, turned, new Vector3d(arrival.x(), arrival.y(), arrival.z()), new Vector3d(r.x(), r.y(), r.z()));
		boolean upright = PlayerOrientation.isUpright();

		Vec3 goes = room == null ? new Vec3(r.x(), r.y(), r.z()) : room.position();
		vehicle.snapTo(goes.x, goes.y, goes.z, r.yaw(), vehicle.getXRot());
		vehicle.setDeltaMovement(r.vx(), r.vy(), r.vz());
		float yaw = upright ? look.yaw() : oldYaw, pitch = upright ? look.pitch() : oldPitch;

		for (Entity rider : vehicle.getIndirectPassengers()) {
			rider.getVehicle().positionRider(rider);
			rider.xo = rider.xOld = rider.getX();
			rider.yo = rider.yOld = rider.getY();
			rider.zo = rider.zOld = rider.getZ();
		}

		player.setYRot(yaw);
		player.yRotO = yaw;
		player.setXRot(pitch);
		player.xRotO = pitch;

		if (upright) {
			player.setYHeadRot(yaw);
			player.setYBodyRot(yaw);
			player.yBob = player.yBobO = yaw;
			player.xBob = player.xBobO = pitch;
			CameraRoll.start(turn.mul(cameraOrientation(oldYaw, oldPitch), new Quaternionf()).mul(cameraOrientation(yaw, pitch).invert()), turn.transform(new Vector3f(0, 1, 0)));
		} else {
			PlayerOrientation.changeFrame(turn);
		}

		lastCrossingMillis = System.currentTimeMillis();
		level.getChunkSource().updateViewCenter(player.chunkPosition().x(), player.chunkPosition().z());
		ClientPlayNetworking.send(new HandoffPayload(to.body().number(), to.id(), vehicle.getX(), vehicle.getY(), vehicle.getZ(), r.vx(), r.vy(), r.vz(), yaw, pitch, true, r.yaw()));
	}

	/** Over an edge of a planet drawn as a ball, steering something: it goes on as if there were none, with everyone on it. */
	private static void overRound(LocalPlayer player, Entity vehicle, ClientLevel level, Frame from, RoundWalk.Over over) {
		Vec3 v = RoundWalk.turn(over.turn(), vehicle.getDeltaMovement());
		Vector3d ahead = over.turn().transform(new Vector3d(0, 0, 1));
		float turned = Handoff.yawOf(ahead);
		goOver(vehicle, over);
		vehicle.setDeltaMovement(v);
		vehicle.setYRot(vehicle.getYRot() + turned);
		vehicle.yRotO += turned;

		for (Entity rider : vehicle.getIndirectPassengers()) {
			rider.getVehicle().positionRider(rider);
			Vec3 on = rider.position().subtract(over.at());
			rider.xo = rider.xOld = over.from().x + on.x;
			rider.yo = rider.yOld = over.from().y + on.y;
			rider.zo = rider.zOld = over.from().z + on.z;
		}

		PlayerOrientation.goOver(player, RoundWalk.forView(over.turn()), over.level());
		lastCrossingMillis = System.currentTimeMillis();
		level.getChunkSource().updateViewCenter(player.chunkPosition().x(), player.chunkPosition().z());
		ClientPlayNetworking.send(new HandoffPayload(from.body().number(), over.to().id(), vehicle.getX(), vehicle.getY(), vehicle.getZ(), v.x, v.y, v.z, player.getYRot(), player.getXRot(), true,
				vehicle.getYRot()));
	}

	/** For tests: the last gravity notice shown (whose gravity, or entering or leaving a weightless cluster), as text. */
	public static volatile String lastGravityNotice = "";

	private static void announce(LocalPlayer player, Component notice) {
		lastGravityNotice = notice.getString();
		player.sendOverlayMessage(notice.copy().withStyle(ChatFormatting.AQUA));
	}

	/**
	 * Says above the hotbar whose gravity the player has just come under: "Entering Pebble's gravity"
	 * on the way in to a moon or planet, "Leaving Pebble's gravity for Cradle's" on the way out.
	 */
	private static void announceGravity(Universe universe, LocalPlayer player, BodySpec from, BodySpec to) {
		announce(player, universe.parent(to) == from
				? Component.translatable("outercraft.gravity.enter", to.name())
				: Component.translatable("outercraft.gravity.leave", from.name(), to.name()));
	}

	/**
	 * Where to put a player crossing from one face to the next, or null to keep them where they are for
	 * now. Works out where they would fit on the far side (standing, crouching or crawling, nudged as
	 * little as possible) and where its gravity would then let them come to rest. Usually that is on
	 * the far side, and they cross. Not if it is back over the boundary, down the tunnel they came by, say: they would be
	 * turned back there, and go to and fro. (Underground {@link #room} says it all.) Also null if there is
	 * nowhere to be on the far side at all.
	 */
	private static CrossingFit.@Nullable Placement faceCrossing(LocalPlayer player, Frame to, Handoff.Result r) {
		boolean free = player.getAbilities().flying || player.isFallFlying();

		// Taking hold of a ladder or vine on the far side (it is not in this map, so it is looked for
		// there): standing beside it, they hang on rather than come to rest anywhere, so they only need
		// to be clear of being handed straight back.
		if (!free && !underground && EdgeClimbing.near(player.level(), r.x(), r.y(), r.z())) {
			CrossingFit.Placement holding = CrossingFit.find(player, new Vec3(r.x(), r.y(), r.z()), player.getPose(), true);

			if (holding != null) {
				Vec3 p = holding.position();

				if (EdgeClimbing.climbableAt(player.level(), p.x, p.y, p.z) && Handoff.targetFace(to.body(), to.face(), p.x, p.y, p.z) == to.face()) {
					return holding;
				}
			}
		}

		boolean falls = !free && !player.isInWater();
		Rest there = rest(player, new Vec3(r.x(), r.y(), r.z()), player.getPose(), falls);

		if (there == null) {
			return null;
		}

		boolean stays = Handoff.turnsBackTo(to, there.at().x, there.at().y, there.at().z) == null;
		return stays && !underground ? there.placement() : null;
	}

	/** Where a player would fit, and where they would then come to rest (their feet), in one frame's map. */
	private record Rest(CrossingFit.Placement placement, Vec3 at) {
	}

	private static @Nullable Rest rest(LocalPlayer player, Vec3 at, Pose pose, boolean falls) {
		CrossingFit.Placement placement = CrossingFit.find(player, at, pose);

		if (placement == null) {
			return null;
		}

		double drop = falls ? CrossingFit.drop(player, placement, 16) : 0;
		return new Rest(placement, placement.position().subtract(0, drop, 0));
	}

	/** Mirrors vanilla's {@code Camera.setRotation}. */
	private static Quaternionf cameraOrientation(float yaw, float pitch) {
		return new Quaternionf().rotationYXZ((float) Math.PI - yaw * RADIANS, -pitch * RADIANS, 0);
	}
}
