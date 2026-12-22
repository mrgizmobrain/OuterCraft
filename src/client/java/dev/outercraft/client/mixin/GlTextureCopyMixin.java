package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.backend.opengl.DirectStateAccess;

import dev.outercraft.client.render.seam.FaceLightmaps;

/**
 * A texture copied into another away from its corner, on OpenGL. The game's copy hands {@code glBlitFramebuffer}
 * the width and height where it takes the far corners (found on 2026-12-20): a copy to anywhere but the corner
 * came out empty, or turned upside down and stretched. The game only copies whole textures, from corner to corner,
 * where the two are the same; OuterCraft puts each face's lightmap into its neighbors' light atlases, one below the
 * other ({@link FaceLightmaps}). The Vulkan backend's copy takes them as sizes, as asked.
 */
@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlCommandEncoder")
abstract class GlTextureCopyMixin {
	@WrapOperation(method = "copyTextureToTexture", at = @At(value = "INVOKE",
			target = "Lcom/mojang/renderpearl/backend/opengl/DirectStateAccess;blitFrameBuffers(IIIIIIIIIIII)V"))
	private void outercraft$farCorners(DirectStateAccess access, int source, int dest, int srcX0, int srcY0, int width, int height, int dstX0, int dstY0,
			int dstWidth, int dstHeight, int mask, int filter, Operation<Void> original) {
		original.call(access, source, dest, srcX0, srcY0, srcX0 + width, srcY0 + height, dstX0, dstY0, dstX0 + dstWidth, dstY0 + dstHeight, mask, filter);
	}
}
