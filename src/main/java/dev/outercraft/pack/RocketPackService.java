package dev.outercraft.pack;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.item.FuelTank;
import dev.outercraft.item.OuterCraftItems;
import dev.outercraft.item.RocketPackItem;
import dev.outercraft.physics.BodyGravity;
import dev.outercraft.universe.UniverseDimension;

/**
 * Server side of rocket packs: burns the fuel of every pack being fired (by the movement keys each
 * client reports, and the brake, see {@link RocketPackPayload}), and makes the exhaust and the noise.
 * The push itself is the wearer's own client's (see {@link RocketPack#fire}).
 */
public final class RocketPackService {
	private static final Set<UUID> BRAKING = ConcurrentHashMap.newKeySet();

	private RocketPackService() {
	}

	/** A client says its player has pressed or let go of the brake. */
	public static void onBrake(ServerPlayer player, RocketPackPayload payload) {
		if (payload.brake()) {
			BRAKING.add(player.getUUID());
		} else {
			BRAKING.remove(player.getUUID());
		}
	}

	/** A player has left. */
	public static void forget(ServerPlayer player) {
		BRAKING.remove(player.getUUID());
		RocketPack.forget(player);
	}

	/** What a player is asking of their pack, as far as the server knows. */
	public static RocketPack.Keys keysOf(ServerPlayer player) {
		Input input = player.getLastClientInput();
		return new RocketPack.Keys(axis(input.forward(), input.backward()), axis(input.left(), input.right()), axis(input.jump(), input.shift()), input.sprint(),
				BRAKING.contains(player.getUUID()));
	}

	/**
	 * One tick of a player's pack hovering them (see {@link RocketPack#hovers}): its fuel, while lifting
	 * a fall counted only as far as the speed it has been slowed to, and the exhaust and noise below them.
	 */
	private static void hover(ServerLevel level, ServerPlayer player, RocketPack.Keys keys) {
		ItemStack pack = RocketPackItem.worn(player);

		if (!player.getAbilities().instabuild) {
			pack.set(OuterCraftItems.FUEL, Math.max(0, FuelTank.fuel(pack) - RocketPack.hoverBurn(keys)));
		}

		if (keys.up() > 0) {
			double downward = -player.getKnownMovement().y;
			player.fallDistance = Math.min(player.fallDistance, RocketPack.fallFor(downward, BodyGravity.factorAt(level, player.getX(), player.getY(), player.getZ())));
		}

		level.sendParticles(ParticleTypes.FIREWORK, player.getX(), player.getY() + 0.5, player.getZ(), 1, 0.1, 0.05, 0.1, 0.02);

		if (level.getGameTime() % 6 == 0) {
			level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 0.15F, 1.0F);
		}
	}

	private static double axis(boolean plus, boolean minus) {
		return (plus ? 1 : 0) - (minus ? 1 : 0);
	}

	/** Once per tick of each level. */
	public static void tick(ServerLevel level) {
		if (!UniverseDimension.is(level)) {
			return;
		}

		for (ServerPlayer player : level.players()) {
			RocketPack.Keys keys = keysOf(player);

			if (RocketPack.hovers(player, keys)) {
				hover(level, player, keys);
				continue;
			}

			if (!keys.firing() || !RocketPack.usable(player)) {
				continue;
			}

			ItemStack pack = RocketPackItem.worn(player);

			if (!player.getAbilities().instabuild) {
				pack.set(OuterCraftItems.FUEL, Math.max(0, FuelTank.fuel(pack) - keys.burn()));
			}

			player.resetFallDistance();
			Vec3 look = player.getLookAngle();
			// Exhaust out of the back of the pack, or behind whichever way it pushes forward or back.
			Vec3 at = player.position().add(0, player.getBbHeight() / 2, 0).subtract(look.scale(0.5 * (keys.forward() == 0 ? 1 : keys.forward())));
			level.sendParticles(ParticleTypes.FIREWORK, at.x, at.y, at.z, keys.sprint() ? 3 : 1, 0.12, 0.12, 0.12, 0.02);

			if (level.getGameTime() % 6 == 0) {
				level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, 0.2F, keys.brake() ? 0.7F : 1.2F);
			}
		}
	}
}
