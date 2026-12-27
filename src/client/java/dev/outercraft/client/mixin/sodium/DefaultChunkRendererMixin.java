package dev.outercraft.client.mixin.sodium;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import net.minecraft.client.renderer.GameRenderer;

import dev.outercraft.client.compat.sodium.FoldedSodium;
import dev.outercraft.client.render.seam.FaceLightmaps;

/** A face's terrain, the camera's or folded, is drawn with that face's own light (see {@link FaceLightmaps}). */
@Mixin(DefaultChunkRenderer.class)
abstract class DefaultChunkRendererMixin {
	@WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GameRenderer;lightmap()Lcom/mojang/renderpearl/api/textures/GpuTextureView;"))
	private GpuTextureView outercraft$foldedFaceLightmap(GameRenderer renderer, Operation<GpuTextureView> original) {
		return FaceLightmaps.forDraw(original.call(renderer));
	}

	/** Which sides of a section's blocks are left out, as facing away: on a planet drawn as a ball, by how it lies there (Phase 10). */
	@WrapOperation(method = "fillCommandBuffer", at = @At(value = "INVOKE", target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/DefaultChunkRenderer;getVisibleFaces(IIIIII)I"))
	private static int outercraft$sidesOnABall(int cameraX, int cameraY, int cameraZ, int x, int y, int z, Operation<Integer> original) {
		int sides = FoldedSodium.sidesOnABall(x, y, z);
		return sides != 0 ? sides : original.call(cameraX, cameraY, cameraZ, x, y, z);
	}
}
