package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCopy;
import net.minecraft.world.level.Level;

import dev.outercraft.client.render.seam.SeamMeshing;
import dev.outercraft.client.render.seam.SeamRegion;
import dev.outercraft.client.render.seam.SeamView;

/**
 * Where the game takes its block snapshot for building a section (on the render thread): near a cube
 * edge, also copy the neighboring faces' blocks that physically sit in and around the section.
 */
@Mixin(RenderRegionCache.class)
abstract class RenderRegionCacheMixin {
	@Shadow
	private SectionCopy getSectionDataCopy(Level level, int sectionX, int sectionY, int sectionZ) {
		throw new AssertionError();
	}

	@Inject(method = "createRegion", at = @At("RETURN"))
	private void outercraft$addNeighboringFaces(ClientLevel level, long sectionNode, CallbackInfoReturnable<RenderSectionRegion> cir) {
		long start = System.nanoTime();
		SeamView view = SeamMeshing.viewFor(level, sectionNode, (x, y, z) -> getSectionDataCopy(level, x, y, z)::getBlockState);
		SeamMeshing.viewNanos.addAndGet(System.nanoTime() - start);

		if (view != null) {
			((SeamRegion) cir.getReturnValue()).outercraft$setView(view);
		}
	}
}
