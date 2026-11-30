package dev.outercraft.client.mixin.sodium;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import net.caffeinemc.mods.sodium.client.world.cloned.ChunkRenderContext;

import dev.outercraft.client.compat.sodium.SeamContext;
import dev.outercraft.client.render.seam.SeamView;

/** Sodium's snapshot for one section build carries what the section needs from neighboring faces. */
@Mixin(ChunkRenderContext.class)
abstract class ChunkRenderContextMixin implements SeamContext {
	@Unique
	private @Nullable SeamView outercraft$view;

	@Override
	public @Nullable SeamView outercraft$view() {
		return outercraft$view;
	}

	@Override
	public void outercraft$setView(@Nullable SeamView view) {
		outercraft$view = view;
	}
}
