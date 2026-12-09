package dev.outercraft.client.mixin.iris;

import java.util.Map;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import net.irisshaders.iris.Iris;

import dev.outercraft.compat.shaderpacks.PackCloudOptions;

/** A pack loads with its own clouds switched off, so OuterCraft's are the ones drawn (see {@link PackCloudOptions}). */
@Mixin(value = Iris.class, remap = false)
abstract class IrisPackOptionsMixin {
	@ModifyArg(method = "loadExternalShaderpack", at = @At(value = "INVOKE",
			target = "Lnet/irisshaders/iris/shaderpack/ShaderPack;<init>(Ljava/nio/file/Path;Ljava/util/Map;Lcom/google/common/collect/ImmutableList;Z)V"), index = 1)
	private static Map<String, String> outercraft$ownClouds(Map<String, String> chosen) {
		return PackCloudOptions.applied(chosen);
	}
}
