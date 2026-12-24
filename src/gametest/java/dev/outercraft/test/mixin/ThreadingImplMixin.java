package dev.outercraft.test.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.mojang.blaze3d.systems.RenderSystem;

import net.fabricmc.fabric.impl.client.gametest.threading.ThreadingImpl;

import dev.outercraft.client.debug.FrameProbe;

/**
 * In the in-game tests each tick of the client waits for the server's and then for the test's own step, which no game
 * does: that waiting is left out of the frame times ({@link FrameProbe}), so they tell what a player would see.
 */
@Mixin(value = ThreadingImpl.class, remap = false)
abstract class ThreadingImplMixin {
	@Unique
	private static long outercraft$waitingSince;

	@Inject(method = "enterPhase", at = @At("HEAD"))
	private static void outercraft$startWaiting(int phase, CallbackInfo ci) {
		if (phase == ThreadingImpl.PHASE_TEST && RenderSystem.isOnRenderThread()) {
			outercraft$waitingSince = System.nanoTime();
		}
	}

	@Inject(method = "enterPhase", at = @At("RETURN"))
	private static void outercraft$waited(int phase, CallbackInfo ci) {
		if (phase == ThreadingImpl.PHASE_TICK && outercraft$waitingSince != 0 && RenderSystem.isOnRenderThread()) {
			FrameProbe.leaveOut(System.nanoTime() - outercraft$waitingSince);
			outercraft$waitingSince = 0;
		}
	}
}
