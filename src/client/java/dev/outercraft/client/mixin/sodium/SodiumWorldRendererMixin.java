package dev.outercraft.client.mixin.sodium;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.minecraft.core.SectionPos;

import dev.outercraft.client.render.seam.SeamMeshing;

/**
 * Sodium takes over the game's "this section changed" calls (where {@code LevelExtractorMixin} passes
 * them on), and all of them end here. A section's blocks or light are also built into the sections
 * of the neighboring faces' maps that show it, so those are rebuilt too.
 */
@Mixin(SodiumWorldRenderer.class)
abstract class SodiumWorldRendererMixin {
	@Unique
	private boolean outercraft$passingOn;

	@Shadow
	public abstract void scheduleRebuildForChunk(int x, int y, int z, boolean playerChanged);

	@Inject(method = "scheduleRebuildForChunk", at = @At("HEAD"))
	private void outercraft$alsoWhereItIsSeen(int x, int y, int z, boolean playerChanged, CallbackInfo ci) {
		if (outercraft$passingOn) {
			return;
		}

		long[] views = SeamMeshing.loadedViewsOf(x, y, z);

		if (views.length == 0) {
			return;
		}

		outercraft$passingOn = true;

		try {
			for (long node : views) {
				scheduleRebuildForChunk(SectionPos.x(node), SectionPos.y(node), SectionPos.z(node), playerChanged);
			}
		} finally {
			outercraft$passingOn = false;
		}
	}
}
