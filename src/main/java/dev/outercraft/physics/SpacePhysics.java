package dev.outercraft.physics;

import java.util.function.Consumer;

import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.math.FaceTransform;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.pack.RocketPack;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.WorldScale;

/**
 * Applies {@link GravityField} to real entities.
 *
 * <p>Near the ground nothing here does anything. In a body's space frame the game's own movement is
 * replaced outright by free flight. In the band between, the entity gets a mix: the game's movement
 * runs as usual and its resulting speed is then blended with what free flight would have given.
 */
public final class SpacePhysics {
	/**
	 * Speed an attached firework rocket adds each tick it burns, once clear of the atmosphere, in blocks
	 * per tick². A basic rocket burns for 20 to 31 ticks, so it adds 10 to 15 blocks a second: two of
	 * them are about enough to reach a low orbit of the home planet from a standing start.
	 */
	public static final double ROCKET_THRUST = 0.025;

	/**
	 * Under a body's ceiling, rockets, thrusters and packs stop adding speed beyond this (they can still
	 * steer), in blocks per tick, at 1x. Out in space and in weightless clusters there is no such limit,
	 * only fuel (see {@link #speedLimit}).
	 */
	public static final double MAX_ROCKET_SPEED = 3.0;

	private SpacePhysics() {
	}

	/** {@link #MAX_ROCKET_SPEED} in the world being played: √size times faster, as orbits are. */
	public static double maxRocketSpeed() {
		return MAX_ROCKET_SPEED * WorldScale.speed(Universe.layout().scale());
	}

	/**
	 * The most speed thrust may build up for an entity where it is: under a body's ceiling (in a face's
	 * map) {@link #maxRocketSpeed}; out in space and in orbiting plots no limit at all, only fuel, so
	 * slowing down in time is up to the pilot.
	 */
	public static double speedLimit(Entity entity) {
		if (UniverseDimension.is(entity.level())) {
			Frame frame = Universe.layout().frameAt(entity.getX(), entity.getY(), entity.getZ());

			if (frame != null && !frame.isFace() || dev.outercraft.universe.Interstellar.isIn(entity.getX(), entity.getY(), entity.getZ())) {
				return Double.POSITIVE_INFINITY;
			}
		}

		return maxRocketSpeed();
	}

	/** Speed lost in a crash, in blocks per tick, below which nothing is hurt (the elytra's rule). */
	private static final double HARMLESS_CRASH = 0.3;

	/**
	 * How much a crash hurts, by the speed it took off, in blocks per tick: the game's own rule for flying
	 * into a wall with elytra (10 per block a tick, less 3), so a crash at a few blocks a tick is deadly.
	 */
	public static float crashDamage(double speedLost) {
		return (float) Math.max(0, (speedLost - HARMLESS_CRASH) * 10);
	}

	/**
	 * For tests: the damage of the last crash a client player had, and when (epoch milliseconds).
	 * Written on the client only.
	 */
	public static volatile float lastCrashDamage;
	public static volatile long lastCrashMillis;

	/** Where crashes are reported from the client (it, not the server, knows when its player hits something); set by the client. */
	public static volatile @Nullable Consumer<Float> crashReporter;

	/**
	 * After one tick of movement: if the entity has just hit something fast enough to hurt, it is hurt
	 * (a player's own client reports it to the server, see {@link #crashReporter}). In a face's map, only
	 * hitting something sideways counts, since coming down onto the ground is the game's own fall damage;
	 * in a weightless cluster, any direction does.
	 *
	 * @param before its velocity before this tick's movement
	 */
	public static void checkCrash(LivingEntity entity, Vec3 before) {
		if (!entity.horizontalCollision && !entity.verticalCollision || before.lengthSqr() < 1 || entity.isFallFlying() || exempt(entity)
				|| !UniverseDimension.is(entity.level())) {
			return;
		}

		Frame frame = Universe.layout().frameAt(entity.getX(), entity.getY(), entity.getZ());

		if (frame == null || frame.isSpace()) {
			return;
		}

		Vec3 after = entity.getDeltaMovement();
		double lost;

		if (frame.isFace()) {
			lost = entity.horizontalCollision ? before.horizontalDistance() - after.horizontalDistance() : 0;
		} else {
			lost = before.length() - after.length();
		}

		float damage = crashDamage(lost);

		if (damage <= 0) {
			return;
		}

		entity.playSound(damage > 4 ? entity.getFallSounds().big() : entity.getFallSounds().small(), 1.0f, 1.0f);

		if (entity.level() instanceof net.minecraft.server.level.ServerLevel level) {
			entity.hurtServer(level, entity.damageSources().flyIntoWall(), damage);
		} else if (entity instanceof Player && crashReporter != null) {
			lastCrashDamage = damage;
			lastCrashMillis = System.currentTimeMillis();
			crashReporter.accept(damage);
		}
	}

	/**
	 * How long something coming down through a body's air catches fire for, in ticks, by its speed: none
	 * up to {@code safe} blocks a tick, then two seconds more for every block a tick faster, at most
	 * twenty seconds. As with any fire, Fire Resistance takes away its harm and Fire Protection most of it.
	 */
	public static int reentryFireTicks(double speed, double safe) {
		return speed <= safe ? 0 : (int) Math.min(400, Math.ceil((speed - safe) * 40));
	}

	/**
	 * @param blend 0 to 1, how orbital the physics is where the entity is
	 * @param gravity orbital gravity there, in the directions of the entity's own plot, blocks per tick²
	 */
	/**
	 * @param share how much of its speed something moves this tick: less round the galaxy's black hole, where time runs
	 *     slower (see {@link dev.outercraft.universe.GalacticCenter})
	 */
	private record Pull(double blend, Vec3 gravity, double share) {
		Pull(double blend, Vec3 gravity) {
			this(blend, gravity, 1);
		}
	}

	/**
	 * Out between the stars, round the galaxy's black hole (Phase 7e; see {@link dev.outercraft.universe.GalacticCenter}):
	 * within its zone one moves only as much of one's speed as time runs there; and near it, it pulls.
	 */
	private static Pull nearTheCenter(dev.outercraft.universe.Interstellar map, Entity entity) {
		org.joml.Vector3dc hole = map.blackHole();
		double dx = hole.x() - entity.getX(), dy = hole.y() - (entity.getY() + entity.getBbHeight() / 2), dz = hole.z() - entity.getZ();
		double rho = Math.sqrt(dx * dx + dy * dy + dz * dz);

		if (rho >= dev.outercraft.universe.GalacticCenter.ZONE || rho < 1e-9) {
			return new Pull(1, Vec3.ZERO);
		}

		// Past its horizon, only in (Phase 7e.2), at its own pace, not slowed.
		Vec3 inside = dev.outercraft.nether.BlackHole.within(entity.getDeltaMovement(), new Vector3d(dx, dy, dz), dev.outercraft.universe.GalacticCenter.HORIZON);

		if (inside != null) {
			return new Pull(1, inside.subtract(entity.getDeltaMovement()), 1);
		}

		double rate = dev.outercraft.universe.GalacticCenter.timeRate(rho);
		double a = dev.outercraft.universe.GalacticCenter.pull(rho) * rate / rho;
		return new Pull(1, new Vec3(dx * a, dy * a, dz * a), rate);
	}

	/** The orbital pull on an entity, or null where the game's own physics applies untouched. */
	private static @Nullable Pull pullOn(Entity entity) {
		if (!UniverseDimension.is(entity.level())) {
			return null;
		}

		Universe universe = UniverseDimension.of(entity.level());
		Frame frame = universe == null ? null : universe.frameAt(entity.getX(), entity.getY(), entity.getZ());

		// Out between the stars (Phase 7c), past every star's sphere: free flight with nothing pulling.
		if (frame == null && dev.outercraft.universe.Interstellar.isIn(entity.getX(), entity.getY(), entity.getZ())) {
			return universe == null ? new Pull(1, Vec3.ZERO) : nearTheCenter(dev.outercraft.universe.Interstellar.of(universe), entity);
		}

		// Weightless: free flight with nothing pulling, touching rock or not.
		if (frame != null && frame.isWeightless()) {
			return new Pull(1, Vec3.ZERO);
		}

		// Anything standing on something is left to the game, however high up it is.
		if (frame == null || (frame.isFace() && entity.onGround())) {
			return null;
		}

		BodySpec body = frame.body();
		FaceTransform transform = frame.transform();
		Vector3d p = transform.plotToBody(new Vector3d(entity.getX(), entity.getY(), entity.getZ()), new Vector3d());
		double blend = frame.isFace() ? GravityField.blend(body, p.x, p.y, p.z) : 1;

		if (blend <= 0) {
			return null;
		}

		Vector3d a = GravityField.acceleration(body, p, new Vector3d());

		if (frame.isFace()) {
			// A face map turns with its body, so things flying freely over it drift as they would over a
			// turning planet; by the ceiling this matches space exactly, where nothing turns.
			Vec3 motion = entity.getDeltaMovement();
			Vector3d v = transform.directionToBody(new Vector3d(motion.x, motion.y, motion.z), new Vector3d());
			GravityField.addTurningPushes(body.spin(), p, v, a);
		}

		transform.directionToPlot(a, a);
		return new Pull(blend, new Vec3(a.x, a.y, a.z));
	}

	/** 0 where the game's own physics applies to this entity untouched, up to 1 for pure free flight. */
	public static double blendOf(Entity entity) {
		Pull pull = pullOn(entity);
		return pull == null ? 0 : pull.blend();
	}

	/** Things that are not falling freely: creative fliers, spectators, riders, swimmers, climbers. */
	private static boolean exempt(LivingEntity entity) {
		return entity.isNoGravity() || entity.isSpectator() || entity.isPassenger() || entity.isInWater() || entity.isInLava() || entity.onClimbable()
				|| (entity instanceof Player player && player.getAbilities().flying);
	}

	/**
	 * One tick of movement for a mob or player; {@code vanilla} is the game's own version of it, given
	 * the movement keys to use. A rocket pack being fired ({@link RocketPack#fire}) pushes first, and
	 * then has the keys to itself.
	 *
	 * @param input the movement keys, or a mob's wish to move
	 */
	public static void travel(LivingEntity entity, Vec3 input, Consumer<Vec3> vanilla) {
		if (dev.outercraft.nether.BandMovement.applies(entity)) {
			dev.outercraft.nether.BandMovement.move(entity, input, ((dev.outercraft.mixin.LivingEntityAccessor) entity).outercraft$jumping());
			return;
		}

		// The black hole's pull on a player on the Nether's floor or roof (asked for on 2026-12-15): under it, it lightens
		// the game's gravity, and up near enough lifts them off to it. (Mobs there are pulled by NetherService.)
		if (entity instanceof Player player && NetherLayers.is(entity.level()) && NetherLayers.layerAt(entity.getZ()) != NetherLayers.Layer.BAND
				&& !player.getAbilities().flying && !player.isSpectator() && !player.isPassenger()) {
			dev.outercraft.nether.BlackHole.pullHere(entity);
		}

		boolean firing = RocketPack.fire(entity);
		Vec3 before = entity.getDeltaMovement();

		if (!exempt(entity) && Weightless.of(entity)) {
			Weightless.move(entity, firing ? Vec3.ZERO : input, !firing && ((dev.outercraft.mixin.LivingEntityAccessor) entity).outercraft$jumping(), firing);
			checkCrash(entity, before);
			return;
		}

		Pull pull = exempt(entity) ? null : pullOn(entity);

		if (pull == null) {
			vanilla.accept(firing ? Vec3.ZERO : input);
			checkCrash(entity, before);
			return;
		}

		Vec3 freeFlight = holdIn(entity, entity.getDeltaMovement().add(pull.gravity()));

		if (pull.blend() >= 1) {
			entity.setDeltaMovement(freeFlight);
			entity.move(MoverType.SELF, pull.share() < 1 ? freeFlight.scale(pull.share()) : freeFlight);
			entity.resetFallDistance();
		} else {
			vanilla.accept(firing ? Vec3.ZERO : input);
			entity.setDeltaMovement(entity.getDeltaMovement().lerp(freeFlight, pull.blend()));
		}

		checkCrash(entity, before);
	}

	/**
	 * A star system's edge (Phase 7b) for anything but a player on their own: past its star's space, its sphere between
	 * the stars ({@link dev.outercraft.universe.PlotLayout.Geometry#spaceRadius}), whatever speed would take anything
	 * farther out is taken away, and a player riding something is told. A player on their own goes on out between the
	 * stars (Phase 7c). Elsewhere the speed is as it was.
	 */
	static Vec3 holdIn(Entity entity, Vec3 speed) {
		if (!dev.outercraft.universe.Interstellar.isIn(entity.getX(), entity.getY(), entity.getZ())) {
			return speed;
		}

		speed = atTheGalaxysEdges(entity, speed);

		if (entity instanceof Player && !entity.isPassenger()) {
			return speed;
		}

		Universe universe = UniverseDimension.of(entity.level());

		if (universe == null) {
			return speed;
		}

		dev.outercraft.universe.Interstellar map = dev.outercraft.universe.Interstellar.of(universe);
		int near = map.nearest(entity.getX(), entity.getY(), entity.getZ());

		if (near < 0) {
			return speed;
		}

		// Held from the edge out, as far as anything could have got past it in a tick.
		Vector3d p = new Vector3d(entity.getX(), entity.getY(), entity.getZ()).sub(map.place(near));
		double edge = map.edge(), out = p.length();

		if (out < edge || out > edge + 64 + speed.length()) {
			return speed;
		}

		// A star's space has space's axes, the world's.
		Vector3d v = new Vector3d(speed.x, speed.y, speed.z);
		p.div(out);
		double outward = v.dot(p);

		if (outward <= 0) {
			return speed;
		}

		v.fma(-outward, p);

		if (entity.getFirstPassenger() instanceof net.minecraft.server.level.ServerPlayer player && player.tickCount % 40 == 0) {
			Universe there = universe.systemFor(near);
			player.sendOverlayMessage(net.minecraft.network.chat.Component.literal("The edge of " + (there == null ? "this" : there.star().name() + "'s")
					+ " system: no farther, for now."));
		}

		return new Vec3(v.x, v.y, v.z);
	}

	/**
	 * The galaxy's edges (Phase 7c.4): its rim and its top and bottom ({@link dev.outercraft.universe.Interstellar#pastTheEdges}),
	 * past which are the corners' blocks and the planets' and moons' spaces. Whatever speed would take anything farther out
	 * is taken away, players too, and a player is told.
	 */
	static Vec3 atTheGalaxysEdges(Entity entity, Vec3 speed) {
		double x = entity.getX(), y = entity.getY(), z = entity.getZ();

		if (!dev.outercraft.universe.Interstellar.pastTheEdges(x, y, z)) {
			return speed;
		}

		double vx = speed.x, vy = speed.y, vz = speed.z;

		if (Math.abs(y) > dev.outercraft.universe.Interstellar.TOP - dev.outercraft.universe.Interstellar.HELD && vy * y > 0) {
			vy = 0;
		}

		double across = Math.hypot(x, z), out = across < 1e-9 ? 0 : (vx * x + vz * z) / across;

		if (across > dev.outercraft.universe.Interstellar.REACH - dev.outercraft.universe.Interstellar.HELD && out > 0) {
			vx -= out * x / across;
			vz -= out * z / across;
		}

		net.minecraft.server.level.ServerPlayer told = entity instanceof net.minecraft.server.level.ServerPlayer self ? self
				: entity.getFirstPassenger() instanceof net.minecraft.server.level.ServerPlayer rider ? rider : null;

		if (told != null && told.tickCount % 40 == 0) {
			told.sendOverlayMessage(net.minecraft.network.chat.Component.literal("The edge of the galaxy: no farther."));
		}

		return new Vec3(vx, vy, vz);
	}

	/** The gravity step of items, arrows and other non-living things; {@code vanilla} is the game's own version. */
	public static void applyGravity(Entity entity, Runnable vanilla) {
		Pull pull = entity.getGravity() == 0 ? null : pullOn(entity);

		if (pull == null) {
			vanilla.run();
			return;
		}

		Vec3 freeFlight = holdIn(entity, entity.getDeltaMovement().add(pull.gravity()));
		vanilla.run();
		entity.setDeltaMovement(entity.getDeltaMovement().lerp(freeFlight, pull.blend()));
	}

	/**
	 * The speed an elytra flier should have after one tick of an attached firework rocket's push.
	 * In the atmosphere that is the game's own rule, which drags the flier's speed toward a fixed
	 * value in the direction they look. In space it is plain thrust: a little more speed that way,
	 * on top of whatever speed they already have, which is what makes orbital maneuvers possible.
	 */
	public static Vec3 rocketBoost(LivingEntity flier, Vec3 vanillaResult) {
		double blend = blendOf(flier);

		if (blend <= 0) {
			return vanillaResult;
		}

		Vec3 before = flier.getDeltaMovement();
		Vec3 thrust = before.add(flier.getLookAngle().scale(ROCKET_THRUST));
		double speed = thrust.length(), limit = Math.max(speedLimit(flier), before.length());

		if (speed > limit) {
			thrust = thrust.scale(limit / speed);
		}

		return vanillaResult.lerp(thrust, blend);
	}
}
