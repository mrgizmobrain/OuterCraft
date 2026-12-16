package dev.outercraft.pack;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.item.FuelTank;
import dev.outercraft.item.RocketPackItem;
import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.physics.ThrusterPush;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * How a rocket pack pushes. Where nothing holds its wearer up (weightless in a cluster of the belt,
 * out in space, or high enough above a planet that flying is mostly orbiting), the movement keys
 * push along the wearer's own forward and sideways, jump and sneak along their own up and down,
 * sprinting doubles both the push and the burn, and the brake slows them toward resting beside
 * whatever they are near: the cluster, the body whose space they are in, or the ground below.
 * Under a body's ceiling nothing pushes them past rocket speed; out in space and in clusters only
 * fuel limits it.
 *
 * <p>Nearer a planet or moon, where the game's own movement holds, the pack hovers: holding jump in
 * the air lifts as hard as a tier III Thruster ({@link #LIFT}), straight up from the ground, for high
 * jumps and falls slowed until they land softly. That is a little less than Cradle's pull, so it never
 * climbs away from Cradle's ground, only from smaller, lighter worlds; once high enough that flying
 * is mostly orbiting, the pack's full controls take over. Once it has lifted, until its wearer lands,
 * the movement keys also push along the ground the way they face ({@link #STEER}, twice that
 * sprinting) and sneak pushes down as hard as jump lifts. On the ground it does nothing, and in the air
 * it does nothing until jump is held, so walking is walking and jumping is jumping.
 *
 * <p>Players move themselves, so the push is worked out on the wearer's own client, from its keys;
 * the server burns the fuel, from the movement keys every client already tells it about and the
 * brake, which it is told separately ({@link RocketPackService}).
 */
public final class RocketPack {
	/** Push per tick of burn, blocks per tick². Five times a tier I Thruster's. */
	public static final double THRUST = 0.02;
	/** Most speed the brake takes off per tick, blocks per tick. */
	public static final double BRAKE = 0.04;
	/** Above a planet, how orbital flight has to be (see {@link SpacePhysics#blendOf}) before the pack's full controls work. */
	public static final double FROM_BLEND = 0.5;
	/** Below that, holding jump in the air lifts this much per tick, and sneak pushes down as much, blocks per tick²: a tier III Thruster's push. */
	public static final double LIFT = ThrusterPush.perTick(3);
	/**
	 * And the movement keys push this much along the ground, blocks per tick²: about twice as fast as
	 * sprinting, with the game's own steering in the air; twice that, and twice the burn, sprinting.
	 */
	public static final double STEER = 0.04;

	/**
	 * What the wearer is asking of the pack this tick.
	 *
	 * @param forward 1 forward, -1 back
	 * @param left 1 left, -1 right
	 * @param up 1 up (jump), -1 down (sneak)
	 */
	public record Keys(double forward, double left, double up, boolean sprint, boolean brake) {
		public static final Keys NONE = new Keys(0, 0, 0, false, false);

		/** Whether any thrust key is down. */
		public boolean pushing() {
			return forward != 0 || left != 0 || up != 0;
		}

		/** Whether the pack fires at all. */
		public boolean firing() {
			return pushing() || brake;
		}

		/** Ticks of fuel one tick of this burns: double while sprinting with a thrust key down. */
		public int burn() {
			return pushing() && sprint ? 2 : firing() ? 1 : 0;
		}
	}

	/** Works out the local player's keys on the client; set by the client, null on a dedicated server. */
	public static @Nullable Function<Player, @Nullable Keys> clientKeys;

	private RocketPack() {
	}

	/**
	 * One tick of a pack: the push from the keys along the wearer's own axes, then the brake. Never
	 * past {@code maxSpeed}, unless already going faster (then never faster still); the brake never
	 * overshoots rest.
	 *
	 * @param velocity relative to what the wearer is near
	 * @param forward the way the wearer looks; {@code left} and {@code up} their own left and up, all unit vectors
	 */
	public static Vec3 step(Vec3 velocity, Vec3 forward, Vec3 left, Vec3 up, Keys keys, double maxSpeed) {
		Vec3 v = velocity;

		if (keys.pushing()) {
			Vec3 way = forward.scale(keys.forward()).add(left.scale(keys.left())).add(up.scale(keys.up()));
			double length = way.length();

			if (length > 1e-9) {
				Vec3 pushed = v.add(way.scale(THRUST * (keys.sprint() ? 2 : 1) / Math.max(1, length)));
				double limit = Math.max(maxSpeed, v.length());
				v = pushed.length() > limit ? pushed.scale(limit / pushed.length()) : pushed;
			}
		}

		if (keys.brake()) {
			double speed = v.length();
			v = speed <= BRAKE ? Vec3.ZERO : v.scale((speed - BRAKE) / speed);
		}

		return v;
	}

	/**
	 * Whether a pack does anything for this entity where it is: worn, with fuel, not flying some other
	 * way, and somewhere nothing holds it up.
	 */
	public static boolean usable(LivingEntity entity) {
		return FuelTank.fuel(RocketPackItem.worn(entity)) > 0 && placeAllows(entity);
	}

	/**
	 * Whether a pack would work for this entity where it is, fuel or no fuel: not flying some other
	 * way, and somewhere nothing holds it up.
	 */
	public static boolean placeAllows(LivingEntity entity) {
		if (entity.isSpectator() || entity.isPassenger() || entity.isFallFlying() || entity.isInWater() || (entity instanceof Player player && player.getAbilities().flying)
				|| !UniverseDimension.is(entity.level())) {
			return false;
		}

		Frame frame = Universe.layout().frameAt(entity.getX(), entity.getY(), entity.getZ());

		// Between the stars, as in space.
		if (frame == null) {
			return dev.outercraft.universe.Interstellar.isIn(entity.getX(), entity.getY(), entity.getZ()) && !entity.onGround();
		}

		if (frame.isWeightless()) {
			return true;
		}

		return !entity.onGround() && (frame.isSpace() || SpacePhysics.blendOf(entity) >= FROM_BLEND);
	}

	/**
	 * Whether holding jump would lift this entity where it is, fuel or no fuel: in the air over a
	 * body's face, not flying, swimming or climbing, and below where the full controls work.
	 */
	public static boolean liftPlaceAllows(LivingEntity entity) {
		if (entity.onGround() || entity.isSpectator() || entity.isPassenger() || entity.isFallFlying() || entity.isInWater() || entity.isInLava() || entity.onClimbable()
				|| (entity instanceof Player player && player.getAbilities().flying) || !UniverseDimension.is(entity.level())) {
			return false;
		}

		Frame frame = Universe.layout().frameAt(entity.getX(), entity.getY(), entity.getZ());
		return frame != null && frame.isFace() && SpacePhysics.blendOf(entity) < FROM_BLEND;
	}

	/** Whether a worn pack with fuel lifts this entity while it holds jump (see {@link #LIFT}). */
	public static boolean canLift(LivingEntity entity) {
		return FuelTank.fuel(RocketPackItem.worn(entity)) > 0 && liftPlaceAllows(entity);
	}

	/** Who is hovering (has lifted and not yet landed), on each side; the client's and the server's own record. */
	private static final Set<UUID> HOVERING_CLIENT = ConcurrentHashMap.newKeySet(), HOVERING_SERVER = ConcurrentHashMap.newKeySet();

	private static Set<UUID> hoveringSet(LivingEntity entity) {
		return entity.level().isClientSide() ? HOVERING_CLIENT : HOVERING_SERVER;
	}

	/** Whether this entity's pack has lifted it since it last landed (see {@link #hovers}). */
	public static boolean isHovering(LivingEntity entity) {
		return hoveringSet(entity).contains(entity.getUUID());
	}

	/** Forgets an entity that has left. */
	public static void forget(LivingEntity entity) {
		hoveringSet(entity).remove(entity.getUUID());
	}

	/**
	 * Once a tick for each wearer, on each side: whether the pack hovers this tick with these keys. It
	 * starts hovering when jump is held in the air where it can lift, and keeps hovering (the movement
	 * keys and sneak working too) until its wearer lands, swims, climbs or flies some other way.
	 */
	public static boolean hovers(LivingEntity entity, Keys keys) {
		Set<UUID> hovering = hoveringSet(entity);

		if (!liftPlaceAllows(entity)) {
			hovering.remove(entity.getUUID());
			return false;
		}

		if (FuelTank.fuel(RocketPackItem.worn(entity)) <= 0) {
			return false;
		}

		if (keys.up() > 0) {
			hovering.add(entity.getUUID());
			return true;
		}

		return keys.pushing() && hovering.contains(entity.getUUID());
	}

	/** One tick of lift alone: {@link #hover} with only jump held. */
	public static Vec3 lift(Vec3 velocity, double maxSpeed) {
		return hover(velocity, new Keys(0, 0, 1, false, false), 0, maxSpeed);
	}

	/**
	 * One tick of hovering: {@link #LIFT} times the up key straight up (a face's map is "Y is up"), and
	 * {@link #STEER} along the ground the way the movement keys point, turned by {@code yaw} as the game
	 * turns walking. Never past {@code maxSpeed} unless already faster.
	 */
	public static Vec3 hover(Vec3 velocity, Keys keys, float yaw, double maxSpeed) {
		double forward = keys.forward(), left = keys.left(), keysDown = Math.sqrt(forward * forward + left * left);
		double push = keysDown < 1e-9 ? 0 : STEER * (keys.sprint() ? 2 : 1) / Math.max(1, keysDown);
		double sin = Math.sin(Math.toRadians(yaw)), cos = Math.cos(Math.toRadians(yaw));
		// As Entity.getInputVector turns the movement keys into a way to go.
		Vec3 pushed = velocity.add((left * cos - forward * sin) * push, keys.up() * LIFT, (forward * cos + left * sin) * push);
		double limit = Math.max(maxSpeed, velocity.length());
		return pushed.length() > limit ? pushed.scale(limit / pushed.length()) : pushed;
	}

	/** Ticks of fuel a tick of hovering burns: double while sprinting with a movement key down. */
	public static int hoverBurn(Keys keys) {
		return keys.sprint() && (keys.forward() != 0 || keys.left() != 0) ? 2 : 1;
	}

	/**
	 * How far a fall counts, in blocks, for something moving down at this speed on ground whose pull is
	 * {@code gravityFactor} times Cradle's: as far as it would have had to fall to be going that fast.
	 * Lifting while falling slows the fall, and with it how hard the landing is.
	 *
	 * @param downward blocks per tick, positive going down
	 */
	public static double fallFor(double downward, double gravityFactor) {
		return downward <= 0 ? 0 : downward * downward / (2 * HOME_GRAVITY * Math.max(gravityFactor, 0.1));
	}

	/** The game's own gravity, Cradle's, blocks per tick². */
	private static final double HOME_GRAVITY = 0.08;

	/**
	 * Called on each tick of a living thing's own movement, before it moves: fires the local player's
	 * pack if they are asking it to and it is usable, or hovers them near the ground.
	 *
	 * @return whether it fired its full controls (so its keys are not also used to walk, clamber or
	 *         push off); hovering leaves the keys to steer with in the air as well
	 */
	public static boolean fire(LivingEntity entity) {
		if (!(entity instanceof Player player) || !entity.level().isClientSide() || clientKeys == null) {
			return false;
		}

		Keys keys = clientKeys.apply(player);

		if (keys == null) {
			return false;
		}

		if (hovers(entity, keys)) {
			entity.setDeltaMovement(hover(entity.getDeltaMovement(), keys, entity.getYRot(), SpacePhysics.speedLimit(entity)));
			return false;
		}

		if (!keys.firing() || !usable(entity)) {
			return false;
		}

		Vec3 forward = entity.getLookAngle(), up = entity.getUpVector(1);
		Vec3 left = up.cross(forward);
		entity.setDeltaMovement(step(entity.getDeltaMovement(), forward, left, up, keys, SpacePhysics.speedLimit(entity)));
		entity.resetFallDistance();
		return true;
	}
}
