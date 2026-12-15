package dev.outercraft.nether;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * How a player moves in the Nether's band, where nothing pulls (Phase 7d, asked for on 2026-12-14): the movement
 * keys paddle slowly the way they point, jump goes up and sneak down, and the thick air slows them to a stop when
 * they let go. (Elsewhere in the Nether the game's own movement, with its gravity faded near the band.)
 */
public final class BandMovement {
	/** How hard the keys paddle, blocks per tick², and the share of speed kept each tick: top speed about {@code PADDLE / (1 - DRAG)}. */
	private static final float PADDLE = 0.02f, SPRINTING = 0.03f;
	private static final double DRAG = 0.9;

	private BandMovement() {
	}

	/** Whether a player moves this way where they are. */
	public static boolean applies(LivingEntity entity) {
		return entity instanceof Player player && NetherLayers.is(entity.level()) && NetherLayers.layerAt(entity.getZ()) == NetherLayers.Layer.BAND
				&& !player.getAbilities().flying && !player.isSpectator() && !player.isPassenger() && !player.isFallFlying();
	}

	/** One tick of a player's movement in the band, in place of the game's. */
	public static void move(LivingEntity entity, Vec3 input, boolean jumping) {
		float push = entity.isSprinting() ? SPRINTING : PADDLE;
		// Across, the way the player faces, as the game moves anything.
		entity.moveRelative(push, new Vec3(input.x, 0, input.z));
		Vec3 v = entity.getDeltaMovement();
		double up = (jumping ? 1 : 0) - (entity.isShiftKeyDown() ? 1 : 0);
		v = v.add(0, up * push, 0);
		entity.setDeltaMovement(v);
		entity.move(MoverType.SELF, v);
		entity.setDeltaMovement(entity.getDeltaMovement().scale(DRAG));
		entity.resetFallDistance();
	}
}
