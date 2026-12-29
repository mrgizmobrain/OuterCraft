package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;

import dev.outercraft.client.render.seam.FaceLightmaps;
import dev.outercraft.client.round.RoundUniforms;

/** A face's terrain, the camera's or folded, is drawn with that face's own light (see {@link FaceLightmaps}), and on a planet drawn as a ball its sea ends at the edge ({@link RoundUniforms}). */
@Mixin(ChunkSectionsToRender.class)
abstract class ChunkSectionsToRenderMixin {
	@WrapOperation(method = "renderGroup", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;lightmap()Lcom/mojang/renderpearl/api/textures/GpuTextureView;"))
	private GpuTextureView outercraft$foldedFaceLightmap(GameRenderer renderer, Operation<GpuTextureView> original) {
		return FaceLightmaps.forDraw(original.call(renderer));
	}

	@Inject(method = "renderLayers", at = @At("HEAD"))
	private void outercraft$layers(ChunkSectionLayer[] layers, GpuSampler sampler, RenderPass pass, GpuTextureView atlas, GpuTextureView lightmap, @Nullable RenderPipeline override,
			@Nullable RenderPipeline overrideMultidraw, CallbackInfo ci) {
		RoundUniforms.layers(pass, layers[0] == ChunkSectionLayer.TRANSLUCENT);
	}

	@Inject(method = "renderLayers", at = @At("RETURN"))
	private void outercraft$layersDone(ChunkSectionLayer[] layers, GpuSampler sampler, RenderPass pass, GpuTextureView atlas, GpuTextureView lightmap, @Nullable RenderPipeline override,
			@Nullable RenderPipeline overrideMultidraw, CallbackInfo ci) {
		RoundUniforms.layers(pass, false);
	}
}
