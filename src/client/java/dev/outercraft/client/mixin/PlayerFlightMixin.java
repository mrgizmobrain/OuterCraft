package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.view.TiltedFlight;

/** Creative and spectator flight follows the local player's own axes while they are tilted (see {@link TiltedFlight}). */
@Mixin(Player.class)
abstract class PlayerFlightMixin {
	@Inject(method = "travel", at = @At("HEAD"), cancellable = true)
	private void outercraft$flyAlongTheView(Vec3 input, CallbackInfo ci) {
		if (TiltedFlight.travel((Player) (Object) this, input)) {
			ci.cancel();
		}
	}
}
