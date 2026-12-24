package dev.outercraft.client.mixin.iris;

import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.irisshaders.iris.uniforms.CommonUniforms;

/** The sky's color as Iris gives it to the pack (see {@code IrisSky.daySky}, and for tests). */
@Mixin(value = CommonUniforms.class, remap = false)
public interface CommonUniformsAccessor {
	@Invoker("getSkyColor")
	static Vector3d outercraft$skyColor() {
		throw new AssertionError();
	}
}
