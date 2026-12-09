package dev.outercraft.client.mixin.iris;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.targets.RenderTargets;

/** The pack's render targets, for OuterCraft's own drawing (see IrisTargets). */
@Mixin(value = IrisRenderingPipeline.class, remap = false)
public interface IrisRenderingPipelineAccessor {
	@Accessor("renderTargets")
	RenderTargets outercraft$renderTargets();
}
