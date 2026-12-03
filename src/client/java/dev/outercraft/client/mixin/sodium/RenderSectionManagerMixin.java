package dev.outercraft.client.mixin.sodium;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.LevelChunkSection;

import dev.outercraft.client.render.seam.SeamMeshing;

/**
 * Sodium never builds or draws a section it finds all air when it is added. A section that is empty
 * in its own face's map can still have a neighboring face's blocks built into it; such a section is
 * taken as not empty; and when a neighboring face's section arrives, the sections that show it are
 * built again (they may have been taken as empty before it came).
 */
@Mixin(RenderSectionManager.class)
abstract class RenderSectionManagerMixin {
	@Shadow
	@Final
	private ClientLevel level;

	@Shadow
	public abstract void scheduleRebuild(int x, int y, int z, boolean playerChanged);

	@WrapOperation(method = "onSectionAdded", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunkSection;hasOnlyAir()Z"))
	private boolean outercraft$notEmptyIfNeighborsShowHere(LevelChunkSection section, Operation<Boolean> original, @Local(argsOnly = true, ordinal = 0) int x,
			@Local(argsOnly = true, ordinal = 1) int y, @Local(argsOnly = true, ordinal = 2) int z) {
		return original.call(section) && !SeamMeshing.hasForeignBlocks(level, SectionPos.asLong(x, y, z));
	}

	@Inject(method = "onSectionAdded", at = @At("TAIL"))
	private void outercraft$rebuildWhereItIsSeen(int x, int y, int z, CallbackInfo ci) {
		for (long node : SeamMeshing.loadedViewsOf(x, y, z)) {
			scheduleRebuild(SectionPos.x(node), SectionPos.y(node), SectionPos.z(node), false);
		}
	}
}
