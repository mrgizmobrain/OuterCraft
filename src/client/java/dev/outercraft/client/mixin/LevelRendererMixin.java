package dev.outercraft.client.mixin;

import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.oit.OitRenderPassProvider;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.state.level.SectionUpdateRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.ClientSeams;
import dev.outercraft.client.debug.ClientCosts;
import dev.outercraft.client.nether.BlackHoleLens;
import dev.outercraft.client.nether.GatewaysOverPicture;
import dev.outercraft.client.nether.GlowOverPicture;
import dev.outercraft.client.render.AtmosphereSky;
import dev.outercraft.client.render.CloudShellRenderer;
import dev.outercraft.client.render.FarGroundRenderer;
import dev.outercraft.client.render.SpaceBackdrop;
import dev.outercraft.client.render.seam.FaceLightmaps;
import dev.outercraft.client.render.seam.FoldedBlockEntities;
import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.client.render.seam.MovedCracks;
import dev.outercraft.client.round.RoundThings;
import dev.outercraft.debug.Costs;
import dev.outercraft.universe.Seams;

/** Seam fixes in the game's world renderer, and where planets' clouds go in. */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	/**
	 * Draws the black selection outline where the block physically is when the crosshair is on a
	 * block of a neighboring planet face, instead of thousands of blocks away in that face's own map.
	 */
	@WrapOperation(
			method = "submitBlockOutline",
			at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V"))
	private void outercraft$outlineAcrossFaces(PoseStack poseStack, double x, double y, double z, Operation<Void> original, @Local(argsOnly = true) LevelRenderState state) {
		BlockPos pos = state.blockOutlineRenderState.pos();

		if (RoundThings.block(poseStack, pos)) {
			return;
		}

		Seams.Pair pair = ClientSeams.toPlayer(pos.getX(), pos.getZ());

		if (pair == null) {
			original.call(poseStack, x, y, z);
			return;
		}

		// The block's corner, moved into the player's map; the shape is then turned about that corner.
		Vec3 corner = pair.map(Vec3.atLowerCornerOf(pos));
		Vec3 camera = state.cameraRenderState.pos;
		float[] m = pair.rotation().toColumnMajor3x3();
		original.call(poseStack, corner.x - camera.x, corner.y - camera.y, corner.z - camera.z);
		poseStack.mulPose(new Matrix4f(m[0], m[1], m[2], 0, m[3], m[4], m[5], 0, m[6], m[7], m[8], 0, 0, 0, 0, 1));
	}

	@Shadow
	@Final
	private LevelRenderState levelRenderState;

	// ---- On a planet drawn as a ball (Phase 10, see RoundThings) ----

	/** Creatures and the like stand where their place is drawn. */
	@WrapOperation(method = "submitEntities", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/entity/EntityRenderDispatcher;submit(Lnet/minecraft/client/renderer/entity/state/EntityRenderState;Lnet/minecraft/client/renderer/state/level/CameraRenderState;DDDLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/SubmitNodeCollector;)V"))
	private void outercraft$creaturesOnTheBall(EntityRenderDispatcher dispatcher, EntityRenderState state, CameraRenderState camera, double x, double y, double z,
			PoseStack poseStack, SubmitNodeCollector output, Operation<Void> original) {
		RoundThings.creature(camera, poseStack, x, y, z, (atX, atY, atZ) -> original.call(dispatcher, state, camera, atX, atY, atZ, poseStack, output));
	}

	/** Cracks in blocks being dug that are drawn elsewhere, there or over an edge. */
	@Inject(method = "submitBlockDestroyAnimation", at = @At("HEAD"))
	private void outercraft$movedCracks(PoseStack poseStack, SubmitNodeCollector collector, LevelRenderState state, CallbackInfo ci) {
		MovedCracks.submit(poseStack, collector, state);
	}

	/** Chests and the like and blocks on the move lie as the blocks there do. */
	@WrapOperation(method = {"submitBlockEntities", "submitTransientBlocks"},
			at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/vertex/PoseStack;translate(DDD)V"))
	private void outercraft$blocksOnTheBall(PoseStack poseStack, double x, double y, double z, Operation<Void> original) {
		if (!RoundThings.block(poseStack, levelRenderState.cameraRenderState.pos, x, y, z)) {
			original.call(poseStack, x, y, z);
		}
	}

	/** Planets' clouds go in before what is drawn on top of everything, which clears the depth (see {@link dev.outercraft.client.render.CloudShellRenderer#renderNearBeforeOnTop}). */
	@Inject(method = "executeAlwaysOnTop", at = @At("HEAD"))
	private void outercraft$cloudsBeforeOnTop(CallbackInfo ci) {
		CloudShellRenderer.renderNearBeforeOnTop(levelRenderState.cameraRenderState.pos);
	}

	/** The far ground's water, after the world's solid things and before its see-through ones (see {@link FarGroundRenderer#drawWaterInTheWorld}). */
	@Inject(method = "executeClassicTransparency", at = @At("HEAD"))
	private void outercraft$farWater(ChunkSectionsToRender sections, FeatureRenderDispatcher.PreparedFrame features, RenderPass pass, CallbackInfo ci) {
		FarGroundRenderer.drawWaterInTheWorld(pass);
	}

	/** The same with the game's improved transparency, which has passes of its own. */
	@Inject(method = "executeOit", at = @At("HEAD"))
	private void outercraft$farWaterBeforeOit(CallbackInfo ci) {
		FarGroundRenderer.drawWaterInTheWorld(null);
	}

	// ---- Folded faces (Phase 6i, see FoldedFaces) ----

	/** Which face the camera is on this frame, before the game moves its sections to it. */
	@Inject(method = "render", at = @At("HEAD"))
	private void outercraft$noteCameraFace(CallbackInfo ci) {
		FoldedFaces.beginFrame(levelRenderState.cameraRenderState.pos);
		AtmosphereSky.camera = levelRenderState.cameraRenderState;
	}

	/** Beside the game's terrain draw, one for each folded face, made the same way. */
	@WrapOperation(
			method = "render",
			at = {
					@At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;prepareChunkRenders(Lorg/joml/Matrix4fc;Z)Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;"),
					@At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/LevelRenderer;prepareChunkRendersIndirect(Lorg/joml/Matrix4fc;Z)Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;")})
	private ChunkSectionsToRender outercraft$prepareFoldedFaces(LevelRenderer self, Matrix4fc modelView, boolean respectTranslucentOrder, Operation<ChunkSectionsToRender> original) {
		ChunkSectionsToRender own = original.call(self, modelView, respectTranslucentOrder);
		long start = FOLDED.start();
		FoldedFaces.prepareFrame(self, modelView, levelRenderState.cameraRenderState.pos, levelRenderState.cameraRenderState.cullFrustum,
				matrix -> original.call(self, matrix, respectTranslucentOrder));
		FOLDED.stop(start);
		return own;
	}

	@WrapOperation(
			method = {"executeSolid", "executeClassicTransparency"},
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;renderGroup(Lnet/minecraft/client/renderer/chunk/ChunkSectionLayerGroup;Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/renderpearl/api/textures/GpuSampler;Lcom/mojang/renderpearl/api/textures/GpuTextureView;Z)V"))
	private void outercraft$drawFoldedFaces(ChunkSectionsToRender draws, ChunkSectionLayerGroup group, RenderPass pass, GpuSampler sampler, GpuTextureView atlas, boolean wireframe,
			Operation<Void> original) {
		original.call(draws, group, pass, sampler, atlas, wireframe);
		FoldedFaces.drawEach(pass, folded -> original.call(folded, group, pass, sampler, atlas, wireframe));
	}

	@WrapOperation(
			method = "executeOit",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;renderOit(Lcom/mojang/renderpearl/api/textures/GpuSampler;Lnet/minecraft/client/renderer/oit/OitStage;Lnet/minecraft/client/renderer/oit/OitRenderPassProvider$Parameters;Lcom/mojang/renderpearl/api/textures/GpuTextureView;Lcom/mojang/renderpearl/api/textures/GpuTextureView;)V"))
	private void outercraft$drawFoldedFacesOit(ChunkSectionsToRender draws, GpuSampler sampler, OitStage stage, OitRenderPassProvider.Parameters params, GpuTextureView atlas,
			GpuTextureView lightmap, Operation<Void> original) {
		original.call(draws, sampler, stage, params, atlas, FaceLightmaps.forDraw(lightmap));
		FoldedFaces.drawEach(null, folded -> original.call(folded, sampler, stage, params, atlas, FaceLightmaps.forDraw(lightmap)));
	}

	/** After the game draws its block entities, those of the folded faces, turned into place (see {@link dev.outercraft.client.render.seam.FoldedBlockEntities}). */
	@Inject(method = "submitBlockEntities", at = @At("TAIL"))
	private void outercraft$submitFoldedBlockEntities(PoseStack poseStack, LevelRenderState state, SubmitNodeCollector collector,
			CallbackInfo ci) {
		FoldedBlockEntities.submit(poseStack, state, collector, ((LevelRenderer) (Object) this).blockEntityRenderDispatcher());
	}

	/** For tests: the game building its own sections (see {@link FoldedFaces#gameBuilds}). */
	@Inject(method = "compileSections", at = @At("HEAD"))
	private void outercraft$countGameBuilds(CallbackInfo ci) {
		for (SectionUpdateRenderState state : levelRenderState.sectionUpdateRenderStates) {
			FoldedFaces.onGameBuild(state.sectionNode(), levelRenderState.cameraRenderState.pos);
		}
	}

	/** The time spent drawing over the finished picture, and of it the black hole's lens (see Costs). */
	@Unique
	private static final Costs.Meter OVER_PICTURE = ClientCosts.meter("frame over the picture"),
			LENS = ClientCosts.meter("frame black hole lens"),
			FOLDED = ClientCosts.meter("frame folded faces prepared");

	/** The world drawn (with a shader pack, its last pass too): out in space, space laid over the pack's sky (see SpaceBackdrop). */
	@Inject(method = "render", at = @At("RETURN"))
	private void outercraft$spaceBehindThePack(CallbackInfo ci) {
		long start = OVER_PICTURE.start();
		SpaceBackdrop.afterTheWorld(levelRenderState.cameraRenderState);
		// The Nether's gateways' spheres and flares (see GatewaysOverPicture), the black hole's jets and glow and the
		// gateways' coronas (see GlowOverPicture); then its bending of light, of them too (see BlackHoleLens).
		GatewaysOverPicture.afterTheWorld(levelRenderState.cameraRenderState);
		GlowOverPicture.afterTheWorld(levelRenderState.cameraRenderState);
		long lens = LENS.start();
		BlackHoleLens.afterTheWorld(levelRenderState.cameraRenderState);
		LENS.stop(lens);
		OVER_PICTURE.stop(start);
	}

	@Inject(method = "resetLevelRenderData", at = @At("HEAD"))
	private void outercraft$resetFoldedFaces(CallbackInfo ci) {
		FoldedFaces.reset();
	}
}
