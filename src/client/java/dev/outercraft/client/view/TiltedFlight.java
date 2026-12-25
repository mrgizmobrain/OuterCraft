package dev.outercraft.client.view;

import org.joml.Quaternionf;
import org.joml.Vector3f;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.nether.NetherLayers;

/**
 * Creative and spectator flight for a tilted player ({@link PlayerOrientation}), high above a body
 * or in space. The game works flight out in the map's own axes: the movement keys push along its
 * level plane, jump and sneak along its up, and air drag slows each of those its own way. Under or
 * beside a planet the player's own up points somewhere else entirely, so the keys seemed to go the
 * wrong way. Here the same rules are applied in the player's own axes instead: forward is where the
 * view faces, jump is toward the player's own up.
 *
 * <p>Where the view is free (weightless, among the asteroids: see {@link PlayerOrientation#isFree}) there
 * is no level plane at all: forward is straight where the view looks, up or down too, sideways is the
 * view's own, and jump and sneak go toward the view's own up and down.
 */
public final class TiltedFlight {
	private TiltedFlight() {
	}

	/**
	 * The push from jump or sneak while flying, which the game adds straight up or down the map: turned
	 * to the player's own up instead while tilted.
	 */
	public static Vec3 verticalPush(LocalPlayer player, double x, double y, double z) {
		if (!player.getAbilities().flying || !PlayerOrientation.isTilted() && !PlayerOrientation.isFree()) {
			return new Vec3(x, y, z);
		}

		if (PlayerOrientation.isFree()) {
			Vector3f push = PlayerOrientation.freeView(new Quaternionf()).transform(new Vector3f((float) x, (float) y, (float) z));
			return new Vec3(push.x, push.y, push.z);
		}

		Vector3f push = PlayerOrientation.tilt(new Quaternionf()).transform(new Vector3f((float) x, (float) y, (float) z));
		return new Vec3(push.x, push.y, push.z);
	}

	/**
	 * Whether a player stands on something, which ends flight: {@code onGround} as the game has it goes by the map's down, but someone
	 * floating head down in the Nether's band stands by their own, on a block's underside. (Their head against a block's top was a
	 * landing to the game, and switched their flight off; until 2026-12-25.)
	 */
	public static boolean standing(LocalPlayer player, boolean onGround) {
		return PlayerOrientation.isTilted() && NetherLayers.is(player.level()) && PlayerOrientation.up(new Vector3f()).y < -0.9f
				? player.verticalCollision && !player.verticalCollisionBelow : onGround;
	}

	/**
	 * One tick of flight for the local player while tilted, done as the game does it (a push from the
	 * movement keys, the move, then air drag), but in the player's own axes. Returns false, doing
	 * nothing, when the game's own flight applies: not flying, upright, riding, or in water or lava.
	 */
	public static boolean travel(Player player, Vec3 input) {
		if (!(player instanceof LocalPlayer) || !player.getAbilities().flying || player.isPassenger() || player.isInWater() || player.isInLava()
				|| !PlayerOrientation.isTilted() && !PlayerOrientation.isFree()) {
			return false;
		}

		if (PlayerOrientation.isFree()) {
			freeTravel(player, input);
			return true;
		}

		Quaternionf tilt = PlayerOrientation.tilt(new Quaternionf());
		Quaternionf back = new Quaternionf(tilt).conjugate();
		Vector3f v = back.transform(toVector(player.getDeltaMovement()));
		// Whatever is moving along the player's own up keeps 60% of it each tick, as the game's flight does vertically.
		float up = v.y;

		// The movement keys, turned by the yaw as the game does (Entity.getInputVector), within the player's own frame.
		double lengthSqr = input.lengthSqr();

		if (lengthSqr >= 1.0E-7) {
			float speed = player.getAbilities().getFlyingSpeed() * (player.isSprinting() ? 2 : 1);
			Vec3 keys = (lengthSqr > 1 ? input.normalize() : input).scale(speed);
			float sin = Mth.sin(player.getYRot() * Mth.DEG_TO_RAD), cos = Mth.cos(player.getYRot() * Mth.DEG_TO_RAD);
			v.add((float) (keys.x * cos - keys.z * sin), (float) keys.y, (float) (keys.z * cos + keys.x * sin));
		}

		Vector3f move = tilt.transform(new Vector3f(v));
		player.setDeltaMovement(move.x, move.y, move.z);
		player.move(MoverType.SELF, player.getDeltaMovement());

		// Air drag, after any bump into something: 91% a tick across the player's view, 60% of the up and down.
		Vector3f after = back.transform(toVector(player.getDeltaMovement()));
		after.set(after.x * 0.91f, up * 0.6f, after.z * 0.91f);
		tilt.transform(after);
		player.setDeltaMovement(after.x, after.y, after.z);
		return true;
	}

	/** One tick of flight with the view free: as {@link #travel}, in the view's own axes, forward where it looks. */
	private static void freeTravel(Player player, Vec3 input) {
		Quaternionf view = PlayerOrientation.freeView(new Quaternionf());
		Quaternionf back = new Quaternionf(view).conjugate();
		Vector3f v = back.transform(toVector(player.getDeltaMovement()));
		float up = v.y;
		double lengthSqr = input.lengthSqr();

		if (lengthSqr >= 1.0E-7) {
			float speed = player.getAbilities().getFlyingSpeed() * (player.isSprinting() ? 2 : 1);
			Vec3 keys = (lengthSqr > 1 ? input.normalize() : input).scale(speed);
			// The keys' left and forward are the view's own -x and -z.
			v.add((float) -keys.x, (float) keys.y, (float) -keys.z);
		}

		Vector3f move = view.transform(new Vector3f(v));
		player.setDeltaMovement(move.x, move.y, move.z);
		player.move(MoverType.SELF, player.getDeltaMovement());

		Vector3f after = back.transform(toVector(player.getDeltaMovement()));
		after.set(after.x * 0.91f, up * 0.6f, after.z * 0.91f);
		view.transform(after);
		player.setDeltaMovement(after.x, after.y, after.z);
	}

	private static Vector3f toVector(Vec3 v) {
		return new Vector3f((float) v.x, (float) v.y, (float) v.z);
	}
}
