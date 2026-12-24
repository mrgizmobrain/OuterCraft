package dev.outercraft.client.mixin.iris;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import net.irisshaders.iris.shaderpack.properties.ShaderProperties;

import dev.outercraft.compat.shaderpacks.PackSourcePatches;

/** What a pack works out in its settings file by the world's axes is worked out by up at the camera instead (see {@link PackSourcePatches#patchProperties}). */
@Mixin(value = ShaderProperties.class, remap = false)
abstract class ShaderPropertiesMixin {
	@ModifyVariable(method = "<init>(Ljava/lang/String;Lnet/irisshaders/iris/shaderpack/option/ShaderPackOptions;Ljava/lang/Iterable;)V", at = @At("HEAD"), argsOnly = true)
	private static String outercraft$heights(String contents) {
		return PackSourcePatches.patchProperties(contents);
	}
}
