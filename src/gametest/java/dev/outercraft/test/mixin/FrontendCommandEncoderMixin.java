package dev.outercraft.test.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.frontend.FrontendCommandEncoder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.outercraft.test.CardTimes;

/** Where each pass of drawing begins, for {@link CardTimes}. */
@Mixin(value = FrontendCommandEncoder.class, remap = false)
abstract class FrontendCommandEncoderMixin {
	@Inject(method = "createRenderPass(Lcom/mojang/renderpearl/api/commands/RenderPassDescriptor;)Lcom/mojang/renderpearl/api/commands/RenderPass;", at = @At("HEAD"))
	private void outercraft$begins(RenderPassDescriptor descriptor, CallbackInfoReturnable<RenderPass> cir) {
		CardTimes.mark(descriptor.label());
	}
}
