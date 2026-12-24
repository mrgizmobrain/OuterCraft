package dev.outercraft.client.mixin.iris;

import java.util.function.Function;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.irisshaders.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.shaderpack.include.AbsolutePackPath;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import net.irisshaders.iris.shaderpack.properties.ShaderProperties;

import dev.outercraft.client.compat.iris.PackPrograms;

/** Each stage of a pack's programs, once preprocessed, is given OuterCraft's changes as Iris reads it, and can be read again without them (see {@link PackPrograms}). */
@Mixin(value = ProgramSet.class, remap = false)
abstract class ProgramSetMixin implements PackPrograms.Again {
	@Unique
	private @Nullable Supplier<ProgramSet> outercraft$again;
	@Unique
	private @Nullable ProgramSet outercraft$plain;

	@ModifyVariable(method = "<init>", at = @At("HEAD"), argsOnly = true)
	private static Function<AbsolutePackPath, @Nullable String> outercraft$patched(Function<AbsolutePackPath, @Nullable String> sources) {
		return PackPrograms.patched(sources);
	}

	@Inject(method = "<init>", at = @At("RETURN"))
	private void outercraft$keepWhatItWasReadFrom(AbsolutePackPath directory, Function<AbsolutePackPath, @Nullable String> sources, ShaderProperties properties, ShaderPack pack, CallbackInfo ci) {
		if (sources instanceof PackPrograms.Changed changed) {
			outercraft$again = () -> new ProgramSet(directory, changed.sources(), properties, pack);
		}
	}

	@Override
	public @Nullable ProgramSet outercraft$asItIs() {
		if (outercraft$plain == null && outercraft$again != null) {
			outercraft$plain = PackPrograms.asItIs(outercraft$again);
		}

		return outercraft$plain;
	}

	@Override
	public @Nullable ProgramSet outercraft$readAsItIs() {
		return outercraft$plain;
	}
}
