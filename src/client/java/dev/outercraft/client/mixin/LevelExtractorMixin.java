package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.core.SectionPos;

import dev.outercraft.client.render.seam.SeamMeshing;

/**
 * When a section needs rebuilding (a block, its light, or a whole chunk arrived), the sections in the
 * other faces' maps that show it, built into their own terrain, are rebuilt too.
 */
@Mixin(LevelExtractor.class)
abstract class LevelExtractorMixin {
	@Unique
	private boolean outercraft$passingOn;

	@Shadow
	private void setSectionDirty(int sectionX, int sectionY, int sectionZ, boolean playerChanged) {
		throw new AssertionError();
	}

	@Inject(method = "setSectionDirty(IIIZ)V", at = @At("HEAD"))
	private void outercraft$alsoWhereItIsSeen(int sectionX, int sectionY, int sectionZ, boolean playerChanged, CallbackInfo ci) {
		if (outercraft$passingOn) {
			return;
		}

		long[] views = SeamMeshing.viewsOf(sectionX, sectionY, sectionZ);

		if (views.length == 0) {
			return;
		}

		outercraft$passingOn = true;

		try {
			for (long node : views) {
				setSectionDirty(SectionPos.x(node), SectionPos.y(node), SectionPos.z(node), playerChanged);
			}
		} finally {
			outercraft$passingOn = false;
		}
	}
}
