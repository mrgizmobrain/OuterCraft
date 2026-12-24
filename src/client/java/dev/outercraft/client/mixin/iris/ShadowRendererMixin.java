package dev.outercraft.client.mixin.iris;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.irisshaders.iris.shadows.ShadowRenderer;

import dev.outercraft.client.render.FarGroundRenderer;

/** The far ground's water in a pack's shadow map, with the game's own (after Iris has kept a copy of what is solid). */
@Mixin(value = ShadowRenderer.class, remap = false)
abstract class ShadowRendererMixin {
	@Shadow
	@Final
	private boolean shouldRenderTranslucent;

	@Inject(method = "renderShadowPass", at = @At(value = "INVOKE",
			target = "Lnet/irisshaders/iris/shadows/ShadowRenderer;copyPreTranslucentDepth(Lnet/irisshaders/iris/mixin/LevelRendererAccessor;)V", shift = At.Shift.AFTER))
	private void outercraft$farWater(CallbackInfo ci) {
		if (shouldRenderTranslucent) {
			FarGroundRenderer.drawShadowWater();
		}
	}
}
