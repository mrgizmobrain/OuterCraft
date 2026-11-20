package dev.outercraft.client.mixin;

import java.util.Map;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;

import dev.outercraft.client.gui.WorldSizeScreen;

/**
 * Gives the OuterCraft world type a "Customize" button on the world-creation screen, opening the
 * world-size slider. The game keeps its customize screens in a fixed map; this answers for ours.
 */
@Mixin(WorldCreationUiState.class)
abstract class WorldCreationUiStateMixin {
	@WrapOperation(method = {"getPresetEditor", "updatePresetLists"}, at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"))
	private Object outercraft$worldSizeEditor(Map<?, ?> editors, Object preset, Operation<Object> original) {
		Object editor = original.call(editors, preset);
		return editor == null && WorldSizeScreen.PRESET.equals(preset) ? WorldSizeScreen.EDITOR : editor;
	}
}
