package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.server.level.ServerPlayer;

import dev.outercraft.environment.ThinAir;

/**
 * In thin air, moving on foot, swimming or climbing costs air by the block, counted where the game
 * counts it for statistics and hunger ({@link ThinAir#moved}); the hunger it charges there is not
 * counted again.
 */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerBreathMixin {
	@Inject(method = "checkMovementStatistics", at = @At("HEAD"))
	private void outercraft$breathOnTheMove(double dx, double dy, double dz, CallbackInfo ci) {
		ThinAir.moved((ServerPlayer) (Object) this, dx, dy, dz);
	}

	@Inject(method = "checkMovementStatistics", at = @At("RETURN"))
	private void outercraft$movedOn(double dx, double dy, double dz, CallbackInfo ci) {
		ThinAir.movedOn();
	}
}
