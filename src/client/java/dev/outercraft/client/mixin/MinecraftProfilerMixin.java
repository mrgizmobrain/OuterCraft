package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.Minecraft;
import net.minecraft.util.profiling.ProfilerFiller;

import dev.outercraft.client.debug.SlowFrames;

/** While {@link SlowFrames} is armed (tests only), each frame is also profiled by it. */
@Mixin(Minecraft.class)
abstract class MinecraftProfilerMixin {
	@ModifyReturnValue(method = "constructProfiler", at = @At("RETURN"))
	private ProfilerFiller outercraft$profileSlowFrames(ProfilerFiller filler) {
		return SlowFrames.armed() ? ProfilerFiller.combine(filler, SlowFrames.frame()) : filler;
	}
}
