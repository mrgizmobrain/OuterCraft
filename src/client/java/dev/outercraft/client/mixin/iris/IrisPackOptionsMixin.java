package dev.outercraft.client.mixin.iris;

import java.util.Map;
import java.util.Properties;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.irisshaders.iris.Iris;
import net.irisshaders.iris.pipeline.IrisRenderingPipeline;
import net.irisshaders.iris.pipeline.WorldRenderingPipeline;
import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.materialmap.NamespacedId;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;

import dev.outercraft.client.compat.iris.PackPrograms;

/**
 * A pack is loaded for the kind of world the player is in: for the universe with its own clouds switched off, so OuterCraft's are the ones drawn (see
 * {@link PackPrograms#loading}); and as it is, if it fails with OuterCraft's changes.
 */
@Mixin(value = Iris.class, remap = false)
abstract class IrisPackOptionsMixin {
	@ModifyArg(method = "loadExternalShaderpack", at = @At(value = "INVOKE",
			target = "Lnet/irisshaders/iris/shaderpack/ShaderPack;<init>(Ljava/nio/file/Path;Ljava/util/Map;Lcom/google/common/collect/ImmutableList;Z)V"), index = 1)
	private static Map<String, String> outercraft$ownClouds(Map<String, String> chosen) {
		return PackPrograms.loading(chosen);
	}

	@ModifyArg(method = "saveShaderPackConfig(Lnet/irisshaders/iris/shaderpack/ShaderPack;Ljava/nio/file/Path;)V", at = @At(value = "INVOKE",
			target = "Lnet/irisshaders/iris/Iris;tryUpdateConfigPropertiesFile(Ljava/nio/file/Path;Ljava/util/Properties;)V"), index = 1)
	private static Properties outercraft$thePlayersOwn(Properties settings) {
		PackPrograms.saving(settings);
		return settings;
	}

	@Shadow
	private static ShaderPack currentPack;

	@Shadow
	private static void destroyEverything() {
		throw new AssertionError();
	}

	/** (As Iris loads a pack anew, but for making what draws with it, which is what goes on from here.) */
	@Inject(method = "createPipeline", at = @At("HEAD"))
	private static void outercraft$forThisWorld(NamespacedId dimension, CallbackInfoReturnable<WorldRenderingPipeline> cir) {
		if (currentPack != null && PackPrograms.forAnotherWorld()) {
			destroyEverything();
			Iris.loadShaderpack();
		}
	}

	@WrapOperation(method = "createPipeline", at = @At(value = "NEW", target = "(Lnet/irisshaders/iris/shaderpack/programs/ProgramSet;)Lnet/irisshaders/iris/pipeline/IrisRenderingPipeline;"))
	private static IrisRenderingPipeline outercraft$orAsItIs(ProgramSet programs, Operation<IrisRenderingPipeline> create) {
		return PackPrograms.pipeline(programs, set -> create.call(set));
	}
}
