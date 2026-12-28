package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSeams;
import dev.outercraft.client.round.RoundView;
import dev.outercraft.universe.Seams;

/**
 * A particle that starts on a neighboring planet face is moved to where that spot physically is
 * next to the player, with its motion turned to match. From then on it behaves as a particle of the
 * player's own face (so it falls the player's "down", a small inaccuracy). On a planet drawn as a ball it stays in
 * its own face's map, and is drawn where that place is (see {@link SingleQuadParticleMixin}).
 */
@Mixin(ParticleEngine.class)
abstract class ParticleEngineMixin {
	@Inject(method = "add", at = @At("HEAD"))
	private void outercraft$moveToPlayersFace(Particle particle, CallbackInfo ci) {
		Seams.Pair pair = RoundView.now() != null ? null : ClientSeams.toPlayer(particle.x, particle.z);

		if (pair == null) {
			return;
		}

		Vec3 position = pair.map(new Vec3(particle.x, particle.y, particle.z));
		Vec3 speed = pair.rotate(new Vec3(particle.xd, particle.yd, particle.zd));
		particle.setPos(position.x, position.y, position.z);
		particle.xo = position.x;
		particle.yo = position.y;
		particle.zo = position.z;
		particle.setParticleSpeed(speed.x, speed.y, speed.z);
	}
}
