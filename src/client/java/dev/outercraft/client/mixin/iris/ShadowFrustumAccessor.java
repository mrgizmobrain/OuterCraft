package dev.outercraft.client.mixin.iris;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.irisshaders.iris.shadows.frustum.advanced.AdvancedShadowCullingFrustum;

/** The planes that close in all that can shade something in the picture, by which a planet's ground is tested when it is drawn as a ball (see IrisShadows). */
@Mixin(value = AdvancedShadowCullingFrustum.class, remap = false)
public interface ShadowFrustumAccessor {
	@Accessor("planes")
	float[][] outercraft$planes();

	@Accessor("planeCount")
	int outercraft$planeCount();
}
