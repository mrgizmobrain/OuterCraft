package dev.outercraft.client.mixin.iris;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.irisshaders.iris.shaderpack.preprocessor.JcppProcessor;

import dev.outercraft.compat.shaderpacks.PackSourcePatches;

/** Each stage of a pack, once preprocessed, has its sun worked out from the time of day made to read the real one in the universe (see {@link PackSourcePatches}). */
@Mixin(value = JcppProcessor.class, remap = false)
abstract class JcppProcessorMixin {
	@ModifyReturnValue(method = "glslPreprocessSource(Ljava/lang/String;Ljava/lang/Iterable;Lnet/irisshaders/iris/shaderpack/option/RealtimeSettings;)Ljava/lang/String;", at = @At("RETURN"))
	private static String outercraft$realSun(String source) {
		return PackSourcePatches.patch(source);
	}
}
