package dev.outercraft.client.mixin;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.client.SectionUpdateTracker;
import net.minecraft.client.renderer.extract.LevelExtractor;

/** Which of the game's sections need building (see {@link dev.outercraft.client.render.seam.FoldedFaces}). */
@Mixin(LevelExtractor.class)
public interface LevelExtractorAccess {
	@Accessor("sectionUpdateTracker")
	@Nullable SectionUpdateTracker outercraft$sectionUpdateTracker();
}
