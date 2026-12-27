package dev.outercraft.client.mixin;

import java.util.Map;

import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.resources.Identifier;

import dev.outercraft.client.render.seam.TerrainLightPatch;
import dev.outercraft.client.round.RoundUniforms;

/** Whatever draws terrain, the game's own or Sodium's and by whichever stage of its see-through blocks, is handed what planets are drawn as balls by (see {@link RoundUniforms}). */
@Mixin(RenderPipeline.Builder.class)
abstract class RenderPipelineBuilderMixin {
	@Shadow
	@Final
	private Map<ShaderType, Identifier> shaders;

	@Shadow
	public abstract RenderPipeline.Builder withBindGroupLayout(BindGroupLayout layout);

	@Inject(method = "build", at = @At("HEAD"))
	private void outercraft$roundWorlds(CallbackInfoReturnable<RenderPipeline> cir) {
		if (TerrainLightPatch.isTerrain(shaders.get(ShaderType.VERTEX))) {
			withBindGroupLayout(RoundUniforms.LAYOUT);
		}
	}
}
