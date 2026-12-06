package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.render.seam.FoldedFaces;

/**
 * Notes the side a section's water and glass were sorted from, as it is built or sorted (the game's own
 * checks each frame use {@code set} instead): for a folded face, the camera as seen from that face's map.
 */
@Mixin(TranslucencyPointOfView.class)
abstract class TranslucencyPointOfViewMixin {
	@ModifyVariable(method = "of", at = @At("HEAD"), argsOnly = true)
	private static Vec3 outercraft$fromItsOwnMap(Vec3 cameraPos, @Local(argsOnly = true) long sectionNode) {
		return FoldedFaces.cameraFor(sectionNode, cameraPos);
	}
}
