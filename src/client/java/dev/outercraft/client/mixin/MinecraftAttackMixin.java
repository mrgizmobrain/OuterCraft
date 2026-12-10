package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.Minecraft;

import dev.outercraft.client.pack.ReverseThrustControl;

/** With a Thruster in hand, attack fires it in reverse ({@link ReverseThrustControl}): it neither attacks nor breaks blocks. */
@Mixin(Minecraft.class)
abstract class MinecraftAttackMixin {
	@Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
	private void outercraft$reverseThrust(CallbackInfoReturnable<Boolean> info) {
		if (ReverseThrustControl.holding((Minecraft) (Object) this)) {
			info.setReturnValue(false);
		}
	}

	@Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
	private void outercraft$reverseThrustHeld(boolean down, CallbackInfo info) {
		if (ReverseThrustControl.holding((Minecraft) (Object) this)) {
			info.cancel();
		}
	}
}
