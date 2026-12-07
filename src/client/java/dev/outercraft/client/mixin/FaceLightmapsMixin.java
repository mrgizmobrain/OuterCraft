package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.GameRenderer;

import dev.outercraft.client.render.seam.FaceLightmaps;

/** The folded faces' lightmaps are worked out right after the game's own (see {@link FaceLightmaps}), and closed with it. */
@Mixin(GameRenderer.class)
abstract class FaceLightmapsMixin {
	@Inject(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/Lightmap;render(Lnet/minecraft/client/renderer/state/LightmapRenderState;)V", shift = At.Shift.AFTER))
	private void outercraft$foldedFacesLightmaps(CallbackInfo ci) {
		FaceLightmaps.afterGameLightmap(((GameRenderer) (Object) this).gameRenderState().lightmapRenderState);
	}

	@Inject(method = "close", at = @At("TAIL"))
	private void outercraft$closeFoldedFacesLightmaps(CallbackInfo ci) {
		FaceLightmaps.close();
	}
}
