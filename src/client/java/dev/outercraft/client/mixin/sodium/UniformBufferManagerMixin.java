package dev.outercraft.client.mixin.sodium;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import dev.outercraft.client.render.FarGroundRenderer;

/** As without Sodium (see {@code GameRendererFadeMixin}): no fading in of chunks over the far ground. */
@Mixin(UniformBufferManager.class)
abstract class UniformBufferManagerMixin {
	/** A fade this short (seconds) is none, without dividing by zero. */
	private static final double NO_FADE = 1e-4;

	@WrapOperation(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/OptionInstance;get()Ljava/lang/Object;"))
	private Object outercraft$noFadeOverTheFarGround(OptionInstance<?> option, Operation<Object> original) {
		Object value = original.call(option);
		return option == Minecraft.getInstance().options.chunkSectionFadeInTime() && FarGroundRenderer.groundFar() > 0 ? NO_FADE : value;
	}
}
