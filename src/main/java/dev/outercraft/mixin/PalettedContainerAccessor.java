package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;

/** How a container stores its values, to make a one-value container of the same kind (see {@link LevelChunkSectionMixin}). */
@Mixin(PalettedContainer.class)
public interface PalettedContainerAccessor {
	@Accessor("strategy")
	Strategy<?> outercraft$strategy();
}
