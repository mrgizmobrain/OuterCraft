package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.client.render.seam.SeamMeshing;

/**
 * The client's chunk store notes which sections are all air, and the renderer then never builds or
 * draws them. A section that is empty in its own face's map can still have a neighboring face's
 * blocks built into it; such a section is noted as not empty instead.
 */
@Mixin(targets = "net.minecraft.client.multiplayer.ClientChunkCache$Storage")
abstract class ClientChunkStorageMixin {
	@Shadow
	private void markSectionNotEmpty(long sectionNode) {
		throw new AssertionError();
	}

	@Inject(method = "markSectionEmpty", at = @At("HEAD"), cancellable = true)
	private void outercraft$notEmptyIfNeighborsShowHere(long sectionNode, CallbackInfo ci) {
		ClientLevel level = Minecraft.getInstance().level;

		// (Folded faces: a section builds only its own blocks, so it is empty when its own map has none there.)
		if (level != null && !FoldedFaces.FOLDED && SeamMeshing.hasForeignBlocks(level, sectionNode)) {
			markSectionNotEmpty(sectionNode);
			ci.cancel();
		}
	}
}
