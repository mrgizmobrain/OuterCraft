package dev.outercraft.client.mixin.sodium;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSection;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionFlags;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkBuilder;
import net.caffeinemc.mods.sodium.client.render.chunk.data.BuiltSectionInfo;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.RemovableMultiForest;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkVertexType;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.caffeinemc.mods.sodium.client.world.cloned.ClonedChunkSectionCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunkSection;

import dev.outercraft.client.compat.sodium.FoldedSodium;
import dev.outercraft.client.compat.sodium.SectionCopies;
import dev.outercraft.client.render.DrawnSections;
import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.client.render.seam.SeamMeshing;

/**
 * Sodium's section manager. With a manager per face (see {@link FoldedSodium}) they all share one set of
 * builder threads. When a section arrives, the sections of the neighboring faces' maps beside it, which
 * read its blocks turned (for the sides they hide, and light), are built again.
 *
 * <p>(Before folded faces, a neighboring face's blocks were built into the viewing face's sections, so a
 * section of its own all air could still have something to draw: such a section was taken as not empty.)
 */
@Mixin(RenderSectionManager.class)
abstract class RenderSectionManagerMixin implements SectionCopies {
	@Shadow
	@Final
	private ClonedChunkSectionCache sectionCache;

	@Override
	public void outercraft$forget(long node) {
		sectionCache.invalidate(node);
	}

	@Shadow
	@Final
	private ClientLevel level;

	@Shadow
	public abstract void scheduleRebuild(int x, int y, int z, boolean playerChanged);

	@Redirect(method = "<init>", at = @At(value = "NEW", target = "net/caffeinemc/mods/sodium/client/render/chunk/compile/executor/ChunkBuilder"))
	private ChunkBuilder outercraft$shareBuilderThreads(ClientLevel level, ChunkVertexType vertexType) {
		return FoldedSodium.ACTIVE ? FoldedSodium.builder(level, vertexType) : new ChunkBuilder(level, vertexType);
	}

	@Redirect(method = "destroy", at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/compile/executor/ChunkBuilder;shutdown()V"))
	private void outercraft$stopSharedThreadsOnce(ChunkBuilder builder) {
		if (FoldedSodium.ACTIVE) {
			FoldedSodium.shutdown(builder);
		} else {
			builder.shutdown();
		}
	}

	/**
	 * Sodium draws sections out to its render distance across the ground and from top to bottom of the
	 * world, in the manager's own axes. A neighboring face's ground is turned, so that would cut it off
	 * across the camera's ground; it reaches as far as the camera's distance does in any direction.
	 */
	@ModifyReturnValue(method = "getRenderDistance", at = @At("RETURN"))
	private float outercraft$fartherWhenFolded(float distance) {
		return FoldedSodium.ACTIVE && FoldedSodium.isFolded((RenderSectionManager) (Object) this) ? distance * FoldedSodium.FOLDED_REACH : distance;
	}

	/** Nor is it cut off where the fog hides everything, which is a distance in any direction (the fog itself still hides what is past it). */
	@ModifyReturnValue(method = "getEffectiveRenderDistance", at = @At("RETURN"))
	private float outercraft$noFogCutWhenFolded(float distance) {
		return FoldedSodium.ACTIVE && FoldedSodium.isFolded((RenderSectionManager) (Object) this) ? getRenderDistance() : distance;
	}

	@Shadow
	private float getRenderDistance() {
		throw new AssertionError();
	}

	/**
	 * Sodium finds what to draw by walking from the camera's section through the ones it can see into. A
	 * neighboring face's camera is not in that face's ground, so there is nothing to walk from: every
	 * built section in reach is tested against the view instead (Sodium's own way when the camera is
	 * outside its sections), as the game's own renderer does for folded faces. So too where the camera is not over
	 * its own face's ground (see {@link FoldedSodium#canWalk}).
	 */
	@ModifyReturnValue(method = "isOutOfGraph", at = @At("RETURN"))
	private boolean outercraft$noWalkWhenFolded(boolean outside, SectionPos camera) {
		return outside || FoldedSodium.ACTIVE && (FoldedSodium.isFolded((RenderSectionManager) (Object) this) || !FoldedSodium.canWalk(level, camera.getX(), camera.getZ()));
	}

	@Shadow
	private boolean needsGraphUpdate;

	@Shadow
	private boolean needsRenderListUpdate;

	@Shadow
	private boolean isOutOfGraph(SectionPos camera) {
		throw new AssertionError();
	}

	/**
	 * What is found without a walk is looked for again as soon as a section has come, gone or been built. Sodium itself does so only
	 * once the camera moves or turns: arriving near an edge and standing still, most of the next face's ground was built but not
	 * drawn, and the far ground left out there, a hole till the next move (found on 2026-12-24).
	 */
	@Inject(method = "prepareRenderTrees", at = @At("TAIL"))
	private void outercraft$lookAgainAsSectionsChange(Viewport viewport, FogParameters fog, boolean useOcclusionCulling, CallbackInfo ci) {
		if (FoldedSodium.ACTIVE && needsGraphUpdate && isOutOfGraph(viewport.getChunkCoord())) {
			needsGraphUpdate = false;
			needsRenderListUpdate = true;
		}
	}

	@Shadow
	@Final
	private RemovableMultiForest renderableSectionTree;

	/**
	 * Without a walk only sections with something in them, and those never built, are gone through for what is to be built. One that is
	 * all air is not, so a block set in it was missing until the camera came to that face, unless it was the player who set it, close
	 * by (Sodium builds that at once): what others build past an edge, or what grows there (found on 2026-12-26).
	 */
	@Inject(method = "upgradePendingUpdate", at = @At("HEAD"))
	private void outercraft$buildWhatWasAllAir(RenderSection render, int update, CallbackInfoReturnable<Boolean> cir) {
		if (FoldedSodium.ACTIVE && update != 0) {
			renderableSectionTree.add(render);
		}
	}

	/** The one place a section's state changes: built (or built again), or let go of. */
	@Inject(method = "updateSectionInfo", at = @At("HEAD"))
	private void outercraft$noteWhatIsBuilt(RenderSection render, @Nullable BuiltSectionInfo info, CallbackInfoReturnable<Integer> cir) {
		DrawnSections.set(render.getChunkX(), render.getChunkY(), render.getChunkZ(), info != null, info != null && (info.flags & RenderSectionFlags.MASK_HAS_BLOCK_GEOMETRY) != 0);
	}

	/** For tests: what Sodium builds near the camera for its own face (see FoldedSodium#buildsNearby). */
	@Inject(method = "createRebuildTask", at = @At("HEAD"))
	private void outercraft$countNearbyBuilds(RenderSection render, int frame, boolean blocking, long captureTime,
			CallbackInfoReturnable<?> cir) {
		if (!FoldedSodium.ACTIVE) {
			return;
		}

		if (FoldedSodium.isFolded((RenderSectionManager) (Object) this)) {
			FoldedSodium.foldedBuilds.increment();
		} else {
			FoldedSodium.countBuild(render.getChunkX(), render.getChunkY(), render.getChunkZ());
		}
	}

	@WrapOperation(method = "onSectionAdded", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;hasOnlyAir()Z"))
	private boolean outercraft$notEmptyIfNeighborsShowHere(LevelChunkSection section, Operation<Boolean> original, @Local(argsOnly = true, ordinal = 0) int x,
			@Local(argsOnly = true, ordinal = 1) int y, @Local(argsOnly = true, ordinal = 2) int z) {
		return original.call(section) && (FoldedFaces.FOLDED || !SeamMeshing.hasForeignBlocks(level, SectionPos.asLong(x, y, z)));
	}

	@Inject(method = "onSectionAdded", at = @At("TAIL"))
	private void outercraft$rebuildWhereItIsSeen(int x, int y, int z, CallbackInfo ci) {
		long[] views = SeamMeshing.loadedViewsOf(x, y, z);

		if (views.length == 0) {
			return;
		}

		// Those sections are other faces' managers' (the renderer passes each to its own).
		SodiumWorldRenderer renderer = FoldedSodium.ACTIVE ? SodiumWorldRenderer.instanceNullable() : null;

		for (long node : views) {
			if (renderer != null) {
				renderer.scheduleRebuildForChunk(SectionPos.x(node), SectionPos.y(node), SectionPos.z(node), false);
			} else {
				scheduleRebuild(SectionPos.x(node), SectionPos.y(node), SectionPos.z(node), false);
			}
		}
	}
}
