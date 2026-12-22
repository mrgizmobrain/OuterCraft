package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;

import dev.outercraft.client.render.seam.FaceLightmaps;

/** A face's terrain, the camera's or folded, is drawn with that face's own light (see {@link FaceLightmaps}). */
@Mixin(ChunkSectionsToRender.class)
abstract class ChunkSectionsToRenderMixin {
	@WrapOperation(method = "renderGroup", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;lightmap()Lcom/mojang/renderpearl/api/textures/GpuTextureView;"))
	private GpuTextureView outercraft$foldedFaceLightmap(GameRenderer renderer, Operation<GpuTextureView> original) {
		return FaceLightmaps.forDraw(original.call(renderer));
	}
}
