package dev.outercraft.test.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.Minecraft;

import dev.outercraft.test.CardTimes;

/** Where each frame begins, for {@link CardTimes}. */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Inject(method = "renderFrame", at = @At("HEAD"))
	private void outercraft$begins(boolean advanceGameTime, CallbackInfo ci) {
		CardTimes.mark(() -> "frame");
	}
}
