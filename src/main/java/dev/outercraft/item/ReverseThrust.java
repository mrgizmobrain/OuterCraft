package dev.outercraft.item;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.jspecify.annotations.Nullable;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.physics.SpacePhysics;

/**
 * A Thruster fired in reverse (Phase 7c.2): holding attack with one in hand pushes the opposite way to where its
 * holder looks, as hard as it pushes forward and burning fuel as fast, so that one can watch where one is going and
 * slow down at the same time. A Thruster in the main hand, or in the off hand with the main hand empty; it does not
 * attack or break blocks.
 *
 * <p>Players move themselves, so the push is the holder's own client's; it tells the server when it starts and stops
 * ({@link ReverseThrustPayload}), and the server burns the fuel and makes the noise.
 */
public final class ReverseThrust {
	private static final Set<UUID> REVERSING = ConcurrentHashMap.newKeySet();

	private ReverseThrust() {
	}

	/** The hand holding the Thruster that attack fires in reverse, or null. */
	public static @Nullable InteractionHand hand(Player player) {
		if (player.getMainHandItem().getItem() instanceof ThrusterItem) {
			return InteractionHand.MAIN_HAND;
		}

		return player.getMainHandItem().isEmpty() && player.getOffhandItem().getItem() instanceof ThrusterItem ? InteractionHand.OFF_HAND : null;
	}

	/** Whether a player can fire a Thruster in reverse now: one in hand with fuel, and not already firing one forward. */
	public static boolean can(Player player) {
		InteractionHand hand = hand(player);
		return hand != null && !player.isUsingItem() && ThrusterItem.fuel(player.getItemInHand(hand)) > 0;
	}

	/** One tick of reverse thrust on a velocity: the push back from the look, never past the speed limit there unless already past it. */
	public static Vec3 push(Player player, Vec3 velocity) {
		InteractionHand hand = hand(player);

		if (hand == null) {
			return velocity;
		}

		Vec3 after = velocity.subtract(player.getLookAngle().scale(ThrusterItem.thrust(ThrusterItem.tier(player.getItemInHand(hand)))));
		double limit = Math.max(SpacePhysics.speedLimit(player), velocity.length());
		return after.length() > limit ? after.normalize().scale(limit) : after;
	}

	/** A client says its player has started or stopped. */
	public static void onPayload(ServerPlayer player, ReverseThrustPayload payload) {
		if (payload.on()) {
			REVERSING.add(player.getUUID());
		} else {
			REVERSING.remove(player.getUUID());
		}
	}

	/** A player has left. */
	public static void forget(ServerPlayer player) {
		REVERSING.remove(player.getUUID());
	}

	/** Once per tick of each level: the fuel, the exhaust (ahead of the player) and the noise. */
	public static void tick(ServerLevel level) {
		if (REVERSING.isEmpty()) {
			return;
		}

		for (ServerPlayer player : level.players()) {
			if (!REVERSING.contains(player.getUUID()) || !can(player)) {
				continue;
			}

			ItemStack stack = player.getItemInHand(hand(player));
			int tier = ThrusterItem.tier(stack);

			if (!player.getAbilities().instabuild) {
				stack.set(OuterCraftItems.FUEL, ThrusterItem.fuel(stack) - 1);
			}

			Vec3 look = player.getLookAngle();
			level.sendParticles(ParticleTypes.FIREWORK, player.getX() + look.x, player.getEyeY() + look.y, player.getZ() + look.z, tier, 0.08, 0.08, 0.08, 0.03);

			if (level.getGameTime() % 6 == 0) {
				level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 0.25F, 0.6F + 0.2F * tier);
			}
		}
	}
}
