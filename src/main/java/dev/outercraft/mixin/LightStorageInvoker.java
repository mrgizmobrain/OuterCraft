package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.world.level.lighting.LayerLightSectionStorage;

/** How light each cell is, as the light engine keeps it (see {@link BlockLightEngineMixin}). */
@Mixin(LayerLightSectionStorage.class)
public interface LightStorageInvoker {
	@Invoker("storingLightForSection")
	boolean outercraft$keepsLightOf(long section);

	@Invoker("getStoredLevel")
	int outercraft$light(long cell);

	@Invoker("setStoredLevel")
	void outercraft$setLight(long cell, int light);
}
