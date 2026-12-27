package dev.outercraft.client.mixin.iris;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import com.llamalad7.mixinextras.sugar.Local;

import net.irisshaders.iris.pipeline.programs.ShaderCreator;
import net.irisshaders.iris.pipeline.programs.ShaderKey;

import dev.outercraft.client.compat.iris.PackPrograms;

/** The programs of a shader pack that draw the ground, water and clouds, made to draw planets as balls (see {@link PackPrograms#bent}). */
@Mixin(value = ShaderCreator.class, remap = false)
abstract class ShaderCreatorMixin {
	/** Blocks, as Sodium has them. */
	@ModifyArg(method = {"create", "createShadow"}, index = 1, at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/pipeline/transform/TransformPatcher;"
			+ "patchSodium(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Lnet/irisshaders/iris/gl/blending/AlphaTest;"
			+ "Lit/unimi/dsi/fastutil/objects/Object2ObjectMap;Ljava/util/Set;Z)Ljava/util/Map;"))
	private static @Nullable String outercraft$bendBlocks(@Nullable String vertex, @Local(argsOnly = true) ShaderKey key) {
		return PackPrograms.bent(key, vertex);
	}

	/** All else, the far ground and the clouds among it. */
	@ModifyArg(method = {"create", "createShadow"}, index = 1, at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/pipeline/transform/TransformPatcher;"
			+ "patchVanilla(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Lnet/irisshaders/iris/gl/blending/AlphaTest;"
			+ "ZZZLnet/irisshaders/iris/gl/state/ShaderAttributeInputs;Lit/unimi/dsi/fastutil/objects/Object2ObjectMap;Ljava/util/Set;)Ljava/util/Map;"))
	private static @Nullable String outercraft$bendTheRest(@Nullable String vertex, @Local(argsOnly = true) ShaderKey key) {
		return PackPrograms.bent(key, vertex);
	}
}
