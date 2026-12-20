package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.GameRenderer;
import dev.outercraft.client.render.FarGroundRenderer;

/**
 * The game fades a newly built chunk in from the fog's color. Where the far ground is drawn past the
 * loaded chunks, that showed as a flash of sky over it as each chunk arrived; there the far ground is
 * already in the chunk's place, so the chunk is shown at once instead (the setting itself is left as it is).
 */
@Mixin(GameRenderer.class)
abstract class GameRendererFadeMixin {
	@Inject(method = "extractOptions", at = @At("TAIL"))
	private void outercraft$noFadeOverTheFarGround(CallbackInfo ci) {
		if (FarGroundRenderer.groundFar() > 0) {
			((GameRenderer) (Object) this).gameRenderState().optionsRenderState.chunkSectionFadeInTime = 0;
		}
	}
}
