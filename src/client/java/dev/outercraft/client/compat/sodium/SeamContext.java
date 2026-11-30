package dev.outercraft.client.compat.sodium;

import org.jspecify.annotations.Nullable;

import dev.outercraft.client.render.seam.SeamView;

/**
 * Added by mixin to Sodium's per-build snapshot ({@code ChunkRenderContext}, made on the render
 * thread) and block snapshot ({@code LevelSlice}, used on a worker): what a section near a cube edge
 * needs from neighboring faces, if anything.
 */
public interface SeamContext {
	@Nullable SeamView outercraft$view();

	void outercraft$setView(@Nullable SeamView view);
}
