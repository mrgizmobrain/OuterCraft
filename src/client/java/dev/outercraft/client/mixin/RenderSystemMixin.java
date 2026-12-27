package dev.outercraft.client.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.commands.RenderPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.outercraft.client.round.RoundUniforms;

/** What planets are drawn as balls by goes with every pass, as the projection and the fog do (see {@link RoundUniforms}). */
@Mixin(RenderSystem.class)
abstract class RenderSystemMixin {
	@Inject(method = "bindDefaultUniforms", at = @At("TAIL"))
	private static void outercraft$roundWorlds(RenderPass pass, CallbackInfo ci) {
		pass.setUniform(RoundUniforms.NAME, RoundUniforms.bound());
	}
}
