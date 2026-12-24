package dev.outercraft.client.mixin.iris;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.irisshaders.iris.Iris;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;

import dev.outercraft.client.compat.iris.PackPrograms;

/**
 * In a world of another kind than the one a pack was loaded for (see {@link PackPrograms#loading}), it is loaded anew. Joining a world, Iris goes on
 * with what it made for the title screen or the world before, unless the pack names the overworld among its dimensions: Complementary, Photon, Solas and
 * Sildur's don't, and had their own clouds in the universe (seen on 2026-12-24).
 */
@Mixin(Minecraft.class)
abstract class MinecraftLevelMixin {
	/** (After Iris has done so by itself, where it does: that is at the start of the method that calls this one.) */
	@Inject(method = "updateLevelInEngines(Lnet/minecraft/client/multiplayer/ClientLevel;Z)V", at = @At("HEAD"))
	private void outercraft$packForThisWorld(@Nullable ClientLevel level, boolean stopSound, CallbackInfo ci) {
		if (level != null && Iris.getCurrentPack().isPresent() && PackPrograms.forAnotherWorld()) {
			Iris.getPipelineManager().destroyPipeline();
			// (The pack is loaded as this begins: see IrisPackOptionsMixin.)
			Iris.getPipelineManager().preparePipeline(Iris.getCurrentDimension());
		}
	}
}
