package dev.outercraft.client.mixin;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.gui.components.debug.DebugEntryPosition;
import net.minecraft.client.gui.components.debug.DebugScreenDisplayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;

import dev.outercraft.OuterCraft;
import dev.outercraft.client.debug.PositionReadout;

/** Under the game's own position lines on the F3 screen: where you are on a body, or relative to the star. */
@Mixin(DebugEntryPosition.class)
abstract class DebugEntryPositionMixin {
	@Inject(method = "display", at = @At("TAIL"))
	private void outercraft$universePosition(DebugScreenDisplayer displayer, @Nullable Level level, @Nullable LevelChunk clientChunk, @Nullable LevelChunk serverChunk,
			CallbackInfo ci) {
		var lines = PositionReadout.lines();

		if (!lines.isEmpty()) {
			displayer.addToGroup(OuterCraft.id("position"), lines);
		}
	}
}
