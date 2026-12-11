package dev.outercraft.client.pack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.environment.LocalAir;
import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Coming down through a planet's air faster than a rocket could take you under its ceiling, flames
 * stream back past you from the air in front (re-entry; the server sets you burning, see
 * {@code HandoffService}). Only in the upper air, where flight is still partly orbital.
 */
public final class ReentryGlow {
	/** Most flames a tick, however fast. */
	private static final int MOST = 12;

	private ReentryGlow() {
	}

	public static void tick(Minecraft minecraft) {
		LocalPlayer player = minecraft.player;

		if (player == null || minecraft.level == null || minecraft.isPaused() || !UniverseDimension.is(minecraft.level)) {
			return;
		}

		Vec3 velocity = player.getDeltaMovement();
		double speed = velocity.length();

		if (speed <= SpacePhysics.maxRocketSpeed()) {
			return;
		}

		Frame frame = dev.outercraft.client.ClientSystem.current().frameAt(player.getX(), player.getY(), player.getZ());

		if (frame == null || !frame.isFace() || !LocalAir.hasAir(frame.body()) || SpacePhysics.blendOf(player) <= 0) {
			return;
		}

		Vec3 ahead = velocity.normalize();
		Vec3 front = player.getBoundingBox().getCenter().add(ahead.scale(1.2));
		RandomSource random = player.getRandom();

		for (int i = 0, flames = Math.min(MOST, (int) Math.ceil(speed)); i < flames; i++) {
			minecraft.level.addParticle(i % 3 == 0 ? ParticleTypes.LARGE_SMOKE : ParticleTypes.FLAME,
					front.x + random.nextGaussian() * 0.5, front.y + random.nextGaussian() * 0.5, front.z + random.nextGaussian() * 0.5,
					-ahead.x * 0.8, -ahead.y * 0.8, -ahead.z * 0.8);
		}
	}
}
