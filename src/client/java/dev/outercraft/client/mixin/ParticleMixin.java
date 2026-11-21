package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;

import dev.outercraft.physics.BodyGravity;

/**
 * Particles fall as hard as things do where they start (see {@link BodyGravity#looseFactorAt}): more
 * slowly on light moons, and not at all where the player is weightless or out in space. There the
 * little hop the game gives most of them is left out too, so chips off a broken block fly out evenly
 * in every direction and drift away.
 */
@Mixin(Particle.class)
abstract class ParticleMixin {
	@Shadow
	protected double xd;
	@Shadow
	protected double yd;
	@Shadow
	protected double zd;

	/** How hard this particle falls, as a multiple of the game's own; set as it is made. */
	@Unique
	private float outercraft$fall;

	@Inject(method = "<init>(Lnet/minecraft/client/multiplayer/ClientLevel;DDD)V", at = @At("RETURN"))
	private void outercraft$howHardItFalls(ClientLevel level, double x, double y, double z, CallbackInfo ci) {
		outercraft$fall = (float) BodyGravity.looseFactorAt(level, x, y, z);
	}

	/** The game sends most particles off with a hop upward ({@code + 0.1F}), which means nothing where nothing falls. */
	@Inject(method = "<init>(Lnet/minecraft/client/multiplayer/ClientLevel;DDDDDD)V", at = @At("RETURN"))
	private void outercraft$noHop(ClientLevel level, double x, double y, double z, double xa, double ya, double za, CallbackInfo ci) {
		if (outercraft$fall == 0) {
			yd -= 0.1F;
		}
	}

	/** The game's own version keeps the hop as it is while scaling the rest; with no hop, all of it scales. */
	@Inject(method = "setPower", at = @At("HEAD"), cancellable = true)
	private void outercraft$powerWithoutHop(float power, CallbackInfoReturnable<Particle> cir) {
		if (outercraft$fall == 0) {
			xd *= power;
			yd *= power;
			zd *= power;
			cir.setReturnValue((Particle) (Object) this);
		}
	}

	@ModifyExpressionValue(method = "tick", at = @At(value = "FIELD", target = "Lnet/minecraft/client/particle/Particle;gravity:F", opcode = Opcodes.GETFIELD))
	private float outercraft$localGravity(float gravity) {
		return gravity * outercraft$fall;
	}
}
