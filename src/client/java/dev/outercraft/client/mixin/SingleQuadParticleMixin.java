package dev.outercraft.client.mixin;

import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.util.Mth;

import dev.outercraft.client.round.RoundThings;

/** On a planet drawn as a ball a particle is drawn where its place is drawn (Phase 10), whichever face's map it is in. */
@Mixin(SingleQuadParticle.class)
abstract class SingleQuadParticleMixin extends Particle {
	private SingleQuadParticleMixin(ClientLevel level, double x, double y, double z) {
		super(level, x, y, z);
	}

	@Shadow
	protected abstract void extractRotatedQuad(QuadParticleRenderState state, Quaternionf rotation, float x, float y, float z, float partialTicks);

	@Inject(method = "extractRotatedQuad(Lnet/minecraft/client/renderer/state/level/QuadParticleRenderState;Lnet/minecraft/client/Camera;Lorg/joml/Quaternionf;F)V", at = @At("HEAD"), cancellable = true)
	private void outercraft$onTheBall(QuadParticleRenderState state, Camera camera, Quaternionf rotation, float partialTicks, CallbackInfo ci) {
		Vector3d at = RoundThings.drawn(Mth.lerp(partialTicks, xo, x), Mth.lerp(partialTicks, yo, y), Mth.lerp(partialTicks, zo, z));

		if (at != null) {
			extractRotatedQuad(state, rotation, (float) at.x, (float) at.y, (float) at.z, partialTicks);
			ci.cancel();
		}
	}
}
