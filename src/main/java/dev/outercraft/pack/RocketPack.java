package dev.outercraft.pack;

import java.util.function.Function;

import org.jspecify.annotations.Nullable;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.item.FuelTank;
import dev.outercraft.item.RocketPackItem;
import dev.outercraft.physics.SpacePhysics;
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
 * fuel limits it. On the ground it does nothing, so walking is walking.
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
	/** Above a planet, how orbital flight has to be (see {@link SpacePhysics#blendOf}) before the pack works. */
	public static final double FROM_BLEND = 0.5;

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

		Frame frame = Universe.layout().frameAt(entity.getX(), entity.getZ());

		if (frame == null) {
			return false;
		}

		if (frame.isWeightless()) {
			return true;
		}

		return !entity.onGround() && (frame.isSpace() || SpacePhysics.blendOf(entity) >= FROM_BLEND);
	}

	/**
	 * Called on each tick of a living thing's own movement, before it moves: fires the local player's
	 * pack if they are asking it to and it is usable.
	 *
	 * @return whether it fired (so its keys are not also used to walk, clamber or push off)
	 */
	public static boolean fire(LivingEntity entity) {
		if (!(entity instanceof Player player) || !entity.level().isClientSide() || clientKeys == null) {
			return false;
		}

		Keys keys = clientKeys.apply(player);

		if (keys == null || !keys.firing() || !usable(entity)) {
			return false;
		}

		Vec3 forward = entity.getLookAngle(), up = entity.getUpVector(1);
		Vec3 left = up.cross(forward);
		entity.setDeltaMovement(step(entity.getDeltaMovement(), forward, left, up, keys, SpacePhysics.speedLimit(entity)));
		entity.resetFallDistance();
		return true;
	}
}
