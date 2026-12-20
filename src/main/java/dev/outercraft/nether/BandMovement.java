package dev.outercraft.nether;

import java.util.function.Function;

import org.joml.Quaternionfc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.universe.Universe;

/**
 * How a player moves in the Nether's band, where nothing pulls (Phase 7d, asked for on 2026-12-14): the movement
 * keys paddle slowly the way they point, jump goes up and sneak down, and the air slows them to a stop when
 * they let go. (Elsewhere in the Nether the game's own movement, with its gravity faded near the band.)
 */
public final class BandMovement {
	/** How hard the keys paddle, blocks per tick², and the share of speed kept each tick: top speed about {@code PADDLE / (1 - DRAG)}. */
	private static final float PADDLE = 0.02f, SPRINTING = 0.03f;
	private static final double DRAG = 0.95;

	/**
	 * The tilt of a player's own up from the map's (see the client's PlayerOrientation), or null if upright: in the band
	 * jump and sneak go along their own up, and the movement keys the way their tilted view points (asked for on
	 * 2026-12-16, "keep your up": floating the roof's way up, up is the roof's). Set by the client for its own player.
	 */
	public static volatile Function<LivingEntity, Quaternionfc> tiltOf = entity -> null;

	private BandMovement() {
	}

	/** Whether a player moves this way where they are. */
	public static boolean applies(LivingEntity entity) {
		return entity instanceof Player player && NetherLayers.is(entity.level()) && NetherLayers.layerAt(entity.getZ()) == NetherLayers.Layer.BAND
				&& !player.getAbilities().flying && !player.isSpectator() && !player.isPassenger() && !player.isFallFlying();
	}

	/** One tick of a player's movement in the band, in place of the game's. */
	public static void move(LivingEntity entity, Vec3 input, boolean jumping) {
		// Near the black hole time runs slower (Phase 7e): each tick only that share of it, pushes and pull and drag and all.
		double rate = BlackHole.timeRate(entity);
		float push = (float) ((entity.isSprinting() ? SPRINTING : PADDLE) * rate);
		// Across, the way the player faces, as the game moves anything (Entity.getInputVector), and up or down along
		// their own up; all turned by their tilt.
		double across = input.x * input.x + input.z * input.z;
		Vector3f way = new Vector3f();

		if (across >= 1e-7) {
			double scale = push / Math.max(1, Math.sqrt(across)), sin = Math.sin(Math.toRadians(entity.getYRot())), cos = Math.cos(Math.toRadians(entity.getYRot()));
			way.set((float) ((input.x * cos - input.z * sin) * scale), 0, (float) ((input.z * cos + input.x * sin) * scale));
		}

		way.y = ((jumping ? 1 : 0) - (entity.isShiftKeyDown() ? 1 : 0)) * push;
		Quaternionfc tilt = tiltOf.apply(entity);

		if (tilt != null) {
			tilt.transform(way);
		}

		Vec3 v = entity.getDeltaMovement().add(way.x, way.y, way.z);
		// The black hole's pull (Phase 7e), as everything else in the band is pulled (see NetherService).
		Vector3dc hole = NetherGateways.of(Universe.layout()).blackHole();

		if (Math.abs(entity.getX() - hole.x()) < BlackHole.REACH && Math.abs(entity.getZ() - hole.z()) < BlackHole.REACH) {
			Vector3d pulled = new Vector3d(v.x, v.y, v.z);
			BlackHole.pullOn(hole, entity.getX(), entity.getY() + entity.getBbHeight() / 2, entity.getZ(), pulled);
			v = v.add(new Vec3(pulled.x, pulled.y, pulled.z).subtract(v).scale(rate));
		}

		// Past its horizon, only in (Phase 7e.2), at its own pace, not slowed.
		Vector3d toward = new Vector3d(hole).sub(entity.getX(), entity.getY() + entity.getBbHeight() / 2, entity.getZ());
		Vec3 inside = BlackHole.within(v, toward, BlackHole.HORIZON);

		if (inside != null) {
			entity.setDeltaMovement(inside);
			entity.move(MoverType.SELF, inside);
			entity.resetFallDistance();
			return;
		}

		entity.setDeltaMovement(v);
		entity.move(MoverType.SELF, v.scale(rate));
		entity.setDeltaMovement(entity.getDeltaMovement().scale(Math.pow(DRAG, rate)));
		entity.resetFallDistance();
	}
}
