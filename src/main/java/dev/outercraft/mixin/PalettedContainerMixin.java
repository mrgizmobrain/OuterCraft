package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.util.ThreadingDetector;
import net.minecraft.world.level.chunk.PalettedContainer;

/**
 * Every sub-chunk keeps its blocks and its biomes in a container of its own, and each container came
 * with a detector of two threads using it at once: four objects more (the detector, a semaphore, a lock
 * and their insides) for every container. In a big world's tall chunks (218 sub-chunks each at 10x)
 * that was some 600 MB of memory, more than the blocks themselves took. The detector only ever finds
 * mistakes (it never makes anyone wait), so it is left out: all share one, never used, and taking and
 * letting go of a container does nothing.
 */
@Mixin(PalettedContainer.class)
abstract class PalettedContainerMixin {
	/** One detector for all of them, never used (a container may not be given none). */
	@Unique
	private static final ThreadingDetector OUTERCRAFT$SHARED = new ThreadingDetector("PalettedContainer");

	@Redirect(method = "<init>*", at = @At(value = "NEW", target = "(Ljava/lang/String;)Lnet/minecraft/util/ThreadingDetector;"))
	private static ThreadingDetector outercraft$noDetector(String name) {
		return OUTERCRAFT$SHARED;
	}

	@Inject(method = "acquire", at = @At("HEAD"), cancellable = true)
	private void outercraft$noAcquire(CallbackInfo ci) {
		ci.cancel();
	}

	@Inject(method = "release", at = @At("HEAD"), cancellable = true)
	private void outercraft$noRelease(CallbackInfo ci) {
		ci.cancel();
	}
}
