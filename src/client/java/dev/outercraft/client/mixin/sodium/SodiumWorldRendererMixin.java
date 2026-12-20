package dev.outercraft.client.mixin.sodium;

import java.util.SortedSet;

import org.joml.Matrix4f;
import org.joml.Vector3d;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongCollection;

import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTracker;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.SortBehavior;
import net.caffeinemc.mods.sodium.client.render.chunk.translucent_sorting.trigger.CameraMovement;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.BlockDestructionProgress;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSystem;
import dev.outercraft.client.compat.sodium.FoldedSodium;
import dev.outercraft.client.render.seam.FaceLightmaps;
import dev.outercraft.client.render.seam.FoldedBlockEntities;
import dev.outercraft.client.render.seam.SeamMeshing;
import dev.outercraft.universe.Frame;

/**
 * Sodium's renderer, with a terrain manager per face (see {@link FoldedSodium}): chunks go to their own
 * face's manager; the camera's face's manager is made Sodium's own each frame; the faces next to it are
 * culled, built and drawn by theirs, turned into place.
 *
 * <p>Also: Sodium takes over the game's "this section changed" calls (where {@code LevelExtractorMixin}
 * passes them on), and all of them end here. A section's blocks are read, turned, by the sections of the
 * neighboring faces' maps beside it (for the sides they hide, and light), so those are rebuilt too.
 */
@Mixin(SodiumWorldRenderer.class)
abstract class SodiumWorldRendererMixin {
	@Unique
	private boolean outercraft$passingOn;

	@Unique
	private @Nullable Frame outercraft$view;

	@Shadow
	private ClientLevel level;

	@Shadow
	private int renderDistance;

	@Shadow
	private boolean useTranslucencySorting;

	@Shadow
	private FogParameters lastFogParameters;

	@Shadow
	private RenderSectionManager renderSectionManager;

	@Shadow
	private UniformBufferManager uniformBufferManager;

	@Shadow
	public abstract void scheduleRebuildForChunk(int x, int y, int z, boolean playerChanged);

	@Shadow
	public abstract void renderLayer(ChunkRenderMatrices matrices, TerrainRenderPass pass, double x, double y, double z, FogParameters fogParameters,
			GpuSampler terrainSampler, RenderPass renderPass, @Nullable OitStage stage);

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

	// ---- A manager per face ----

	/** A section changed: its own face's manager builds it again. */
	@Redirect(method = "scheduleRebuildForChunk", at = @At(value = "INVOKE",
			target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/RenderSectionManager;scheduleRebuild(IIIZ)V"))
	private void outercraft$rebuildInItsOwnFace(RenderSectionManager main, int x, int y, int z, boolean playerChanged) {
		outercraft$managerOf(main, x, z).scheduleRebuild(x, y, z, playerChanged);
	}

	@Unique
	private RenderSectionManager outercraft$managerOf(RenderSectionManager main, int chunkX, int chunkZ) {
		if (!FoldedSodium.ACTIVE) {
			return main;
		}

		FoldedSodium.FaceTerrain terrain = FoldedSodium.existing(FoldedSodium.keyOf(chunkX, chunkZ));
		return terrain != null ? terrain.manager : main;
	}

	@Unique
	private FoldedSodium.FaceTerrain outercraft$terrain(FoldedSodium.Key key) {
		return FoldedSodium.terrain(key, k -> {
			RenderSectionManager manager = new RenderSectionManager(level, renderDistance,
					useTranslucencySorting ? SortBehavior.DYNAMIC_DEFER_NEARBY_ZERO_FRAMES : SortBehavior.OFF);
			manager.beforeSectionUpdates();
			return FoldedSodium.newTerrain(k, manager, new UniformBufferManager(level, renderDistance));
		});
	}

	@Unique
	private void outercraft$added(int x, int z) {
		outercraft$terrain(FoldedSodium.keyOf(x, z)).manager.onChunkAdded(x, z);
	}

	@Unique
	private void outercraft$removed(int x, int z) {
		FoldedSodium.FaceTerrain terrain = FoldedSodium.existing(FoldedSodium.keyOf(x, z));

		if (terrain != null) {
			terrain.manager.onChunkRemoved(x, z);
		}
	}

	/** The renderer's state is made anew: Sodium's new manager starts as the one for everything but faces; the chunks there are go to their own. */
	@Redirect(method = "initRenderer", at = @At(value = "INVOKE",
			target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/map/ChunkTracker;forEachChunk(Lit/unimi/dsi/fastutil/longs/LongCollection;Lnet/caffeinemc/mods/sodium/client/render/chunk/map/ChunkTracker$ChunkEventHandler;)V"))
	private void outercraft$sortChunksByFace(LongCollection chunks, ChunkTracker.ChunkEventHandler handler) {
		if (!FoldedSodium.ACTIVE) {
			ChunkTracker.forEachChunk(chunks, handler);
			return;
		}

		FoldedSodium.begin(renderSectionManager, uniformBufferManager);
		ChunkTracker.forEachChunk(chunks, this::outercraft$added);
	}

	@Redirect(method = "processChunkEvents", at = @At(value = "INVOKE",
			target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/map/ChunkTracker;forEachEvent(Lnet/caffeinemc/mods/sodium/client/render/chunk/map/ChunkTracker$ChunkEventHandler;Lnet/caffeinemc/mods/sodium/client/render/chunk/map/ChunkTracker$ChunkEventHandler;)V"))
	private void outercraft$passChunksToTheirFaces(ChunkTracker tracker, ChunkTracker.ChunkEventHandler added, ChunkTracker.ChunkEventHandler removed) {
		if (!FoldedSodium.ACTIVE) {
			tracker.forEachEvent(added, removed);
			return;
		}

		for (FoldedSodium.FaceTerrain terrain : FoldedSodium.all()) {
			terrain.manager.beforeSectionUpdates();
		}

		tracker.forEachEvent(this::outercraft$added, this::outercraft$removed);
	}

	@Inject(method = "deleteRendererState", at = @At("HEAD"))
	private void outercraft$destroyFaces(CallbackInfo ci) {
		if (FoldedSodium.ACTIVE) {
			FoldedSodium.end(renderSectionManager);
		}
	}

	/** Each frame, before Sodium uses it: the camera's face's manager is made Sodium's own (at a crossing, the one swap). */
	@Inject(method = "setupTerrain", at = @At(value = "INVOKE",
			target = "Lnet/caffeinemc/mods/sodium/client/render/SodiumWorldRenderer;processChunkEvents()V", shift = At.Shift.AFTER))
	private void outercraft$camerasFace(Camera camera, Viewport viewport, FogParameters fogParameters, boolean useOcclusionCulling, boolean updateChunksImmediately,
			Matrix4f cullMatrix, CallbackInfo ci) {
		// Not in Iris's shadow pass, which runs on the manager Iris swapped to its shadow lists.
		if (!FoldedSodium.ACTIVE || FoldedSodium.shadowPass()) {
			return;
		}

		boolean nether = FoldedSodium.inNether();
		Frame view = nether ? null : ClientSystem.current().frameAt(camera.position().x, camera.position().y, camera.position().z);
		outercraft$view = view;
		FoldedSodium.leaveShadowPass(renderSectionManager);
		FoldedSodium.FaceTerrain terrain = outercraft$terrain(nether ? FoldedSodium.keyOfNether(camera.position()) : FoldedSodium.keyOf(view));

		if (terrain.manager != renderSectionManager) {
			renderSectionManager = terrain.manager;
			uniformBufferManager = terrain.uniforms;
			renderSectionManager.notifyChangedCamera();
			renderSectionManager.markGraphDirty();
			FoldedSodium.swaps++;
		}
	}

	/** Then the neighboring faces: each culled from the camera as seen from its map, its sections built as needed. */
	@Inject(method = "setupTerrain", at = @At("TAIL"))
	private void outercraft$setUpFoldedFaces(Camera camera, Viewport viewport, FogParameters fogParameters, boolean useOcclusionCulling, boolean updateChunksImmediately,
			Matrix4f cullMatrix, CallbackInfo ci) {
		if (!FoldedSodium.ACTIVE) {
			return;
		}

		// (Also for Iris's shadow pass, culled from the star; see FoldedSodium#matchShadowPass.)
		if (FoldedSodium.inNether()) {
			FoldedSodium.prepareNether(camera.position(), renderSectionManager);
		} else {
			FoldedSodium.prepareFolded(outercraft$view, camera.position(), renderSectionManager);
		}

		for (FoldedSodium.FaceTerrain terrain : FoldedSodium.folded()) {
			FoldedSodium.matchShadowPass(terrain);
			RenderSectionManager manager = terrain.manager;
			Viewport turned = FoldedSodium.viewport(terrain, cullMatrix);
			FogParameters fog = terrain.key.layer() != null ? FoldedSodium.netherFog(fogParameters, terrain, renderDistance) : fogParameters;
			manager.prepareFrame(terrain.there);
			terrain.uniforms.prepareFrame();

			if (FoldedSodium.cameraChanged(terrain, camera.yRot(), camera.xRot())) {
				manager.notifyChangedCamera();
			}

			Vector3d last = FoldedSodium.lastThere(terrain);

			if (last != null && !last.equals(terrain.there)) {
				manager.processGFNIMovement(new CameraMovement(last, terrain.there));
			}

			FoldedSodium.noteThere(terrain);
			manager.prepareRender();
			// Iris's shadow pass keeps lists of its own, but not the culling done on Sodium's own thread: a result
			// taken there would be lost to the usual lists (nothing drawn, nothing built, found on 2026-12-07). So
			// it culls at once, from its own lists, and leaves the thread's work to the usual pass.
			boolean shadow = FoldedSodium.shadowPass();

			if (!shadow) {
				// (Not culled by what hides what: see RenderSectionManagerMixin#noWalkWhenFolded.)
				manager.prepareRenderTrees(turned, fog, false);
			}

			manager.cleanupAndFlip(terrain.uniforms);
			manager.updateChunks(turned, false);
			manager.processChunkBuilds(turned, terrain.uniforms);
			manager.finalizeRenderLists(camera, turned, fog, shadow);
			manager.tickVisibleRenders();
		}
	}

	@Inject(method = "prepareChunkRendering", at = @At("TAIL"))
	private void outercraft$prepareFoldedFaces(ChunkRenderMatrices matrices, double x, double y, double z, CallbackInfo ci) {
		if (!FoldedSodium.ACTIVE) {
			return;
		}

		int drawn = 0;
		boolean shadow = FoldedSodium.shadowPass();

		for (FoldedSodium.FaceTerrain terrain : FoldedSodium.folded()) {
			FoldedSodium.matchShadowPass(terrain);
			terrain.manager.prepareChunkRendering(new ChunkRenderMatrices(matrices.projection(), FoldedSodium.modelView(terrain, matrices.modelView())),
					terrain.there.x, terrain.there.y, terrain.there.z, useTranslucencySorting);
			drawn += terrain.manager.getVisibleChunkCount();

			if (!shadow) {
				FoldedSodium.gatherBlockEntities(terrain);
			}
		}

		if (shadow) {
			FoldedSodium.foldedShadowSectionsLastFrame = drawn;
		} else {
			FoldedSodium.foldedSectionsLastFrame = drawn;
		}
	}

	/**
	 * After Sodium gathers the block entities of the camera's face's sections, those of the folded faces
	 * (as their managers found them shown in the last frame), each seen from the camera as seen from its
	 * face's map; they are drawn turned into place (see FoldedBlockEntities).
	 */
	@Inject(method = "extractBlockEntities", at = @At("TAIL"))
	private void outercraft$foldedBlockEntities(Camera camera, float partialTicks,
			Long2ObjectMap<SortedSet<BlockDestructionProgress>> progression,
			LevelRenderState state, CallbackInfo ci) {
		if (!FoldedSodium.ACTIVE) {
			return;
		}

		Vec3 at = camera.position();

		for (FoldedSodium.FaceTerrain terrain : FoldedSodium.folded()) {
			FoldedSodium.matchShadowPass(terrain);
			Vector3d there = terrain.there;

			if (there == null) {
				continue;
			}

			Vec3 seenFrom = new Vec3(there.x, there.y, there.z);

			for (BlockEntity blockEntity : terrain.blockEntities) {
				if (!blockEntity.isRemoved()) {
					FoldedBlockEntities.extract(terrain.key.face(), blockEntity, seenFrom, at, partialTicks);
				}
			}
		}
	}

	/** After Sodium draws a layer of the camera's face, the neighboring faces' same layer, turned into place. */
	@Inject(method = "drawChunkLayer", at = @At("TAIL"))
	private void outercraft$drawFoldedFaces(RenderPass pass, ChunkSectionLayerGroup group, ChunkRenderMatrices matrices, double x, double y, double z,
			GpuSampler terrainSampler, @Nullable OitStage stage, CallbackInfo ci) {
		if (!FoldedSodium.ACTIVE || FoldedSodium.folded().isEmpty()) {
			return;
		}

		RenderSectionManager main = renderSectionManager;
		UniformBufferManager mainUniforms = uniformBufferManager;

		try {
			for (FoldedSodium.FaceTerrain terrain : FoldedSodium.folded()) {
				FoldedSodium.matchShadowPass(terrain);
				renderSectionManager = terrain.manager;
				uniformBufferManager = terrain.uniforms;
				FaceLightmaps.drawing(terrain.key.face());
				ChunkRenderMatrices turned = new ChunkRenderMatrices(matrices.projection(), FoldedSodium.modelView(terrain, matrices.modelView()));
				Vector3d at = terrain.there;
				FogParameters fog = terrain.key.layer() != null ? FoldedSodium.netherFog(lastFogParameters, terrain, renderDistance)
						: lastFogParameters;

				if (group == ChunkSectionLayerGroup.OPAQUE) {
					renderLayer(turned, DefaultTerrainRenderPasses.SOLID, at.x, at.y, at.z, fog, terrainSampler, pass, stage);
					renderLayer(turned, DefaultTerrainRenderPasses.CUTOUT, at.x, at.y, at.z, fog, terrainSampler, pass, stage);
				} else if (group == ChunkSectionLayerGroup.TRANSLUCENT) {
					renderLayer(turned, DefaultTerrainRenderPasses.TRANSLUCENT, at.x, at.y, at.z, fog, terrainSampler, pass, stage);
				}
			}
		} finally {
			renderSectionManager = main;
			uniformBufferManager = mainUniforms;
			FaceLightmaps.drawing(null);
		}
	}

	@Inject(method = "endFrame", at = @At("TAIL"))
	private void outercraft$endFoldedFrames(CallbackInfo ci) {
		if (!FoldedSodium.ACTIVE) {
			return;
		}

		for (FoldedSodium.FaceTerrain terrain : FoldedSodium.folded()) {
			FoldedSodium.matchShadowPass(terrain);
			terrain.uniforms.endFrame();
		}
	}
}
