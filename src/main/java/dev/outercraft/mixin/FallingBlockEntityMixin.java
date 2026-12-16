package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.world.entity.item.FallingBlockEntity;

import dev.outercraft.nether.BlackHole;

/**
 * Blocks the black hole tears up (Phase 7e) are pulled toward it on both sides, client and server alike, at the start
 * of each tick. The server tells clients where a falling block is only once a second, and clients move it themselves in
 * between: pulled only on the server, a client's guess drifted off and snapped back (asked about on 2026-12-15).
 *
 * <p>Near it their time runs slower (see {@link BlackHole#timeRate}): each tick they move only that share of their
 * speed, and are pulled only that share, so that they slow as they near it, as things falling in are seen to.
 */
@Mixin(FallingBlockEntity.class)
abstract class FallingBlockEntityMixin {
	/** This tick's share of time, and the speed it really has (its movement this tick is that much of it). */
	@Unique
	private double outercraft$rate = 1;

	@Inject(method = "tick", at = @At("HEAD"))
	private void outercraft$pulledByTheBlackHole(CallbackInfo ci) {
		FallingBlockEntity self = (FallingBlockEntity) (Object) this;
		outercraft$rate = 1;

		if (self.isNoGravity()) {
			double rate = BlackHole.timeRate(self);
			BlackHole.pullHere(self, rate);

			if (rate < 1) {
				outercraft$rate = rate;
				self.setDeltaMovement(self.getDeltaMovement().scale(rate));
			}
		}
	}

	@Inject(method = "tick", at = @At("RETURN"))
	private void outercraft$itsOwnSpeedAgain(CallbackInfo ci) {
		if (outercraft$rate < 1) {
			FallingBlockEntity self = (FallingBlockEntity) (Object) this;
			self.setDeltaMovement(self.getDeltaMovement().scale(1 / outercraft$rate));
			outercraft$rate = 1;
		}
	}
}
