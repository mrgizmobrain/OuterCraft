package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;

/** For moving built terrain between the game's sections and the folded faces' (see {@link dev.outercraft.client.render.seam.FoldedFaces}). */
@Mixin(SectionRenderDispatcher.RenderSection.class)
public interface RenderSectionAccess {
	@Invoker("setSectionMesh")
	SectionMesh outercraft$setSectionMesh(SectionMesh mesh);

	@Accessor("uploadedTime")
	void outercraft$setUploadedTime(long time);
}
