package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import com.mojang.renderpearl.api.textures.GpuTexture;

import net.minecraft.client.renderer.Lightmap;

import dev.outercraft.client.render.seam.FaceLightmaps;

/** A lightmap can be copied from, so that each face's lightmap can be put into its neighbors' light atlases (see {@link FaceLightmaps}). */
@Mixin(Lightmap.class)
abstract class FaceLightmapCopyMixin {
	@ModifyArg(method = "<init>", at = @At(value = "INVOKE",
			target = "Lcom/mojang/renderpearl/api/device/GpuDevice;createTexture(Ljava/lang/String;ILcom/mojang/renderpearl/api/GpuFormat;IIII)Lcom/mojang/renderpearl/api/textures/GpuTexture;"), index = 1)
	private int outercraft$copiedFrom(int usage) {
		return usage | GpuTexture.USAGE_COPY_SRC;
	}
}
