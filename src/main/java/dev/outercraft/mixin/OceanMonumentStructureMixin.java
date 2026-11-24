package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentStructure;

import dev.outercraft.worldgen.BuriedMonuments;

/**
 * A monument not yet wholly built is made again from scratch when its chunk is loaded, at the game's
 * fixed height: keep the height it was saved at instead, so one sunk in a buried sea (see
 * {@link BuriedMonuments}) goes on being built where it was begun. (The game's own are saved at its
 * fixed height, so nothing changes for them.)
 */
@Mixin(OceanMonumentStructure.class)
abstract class OceanMonumentStructureMixin {
	@Inject(method = "regeneratePiecesAfterLoad", at = @At("HEAD"))
	private static void outercraft$atTheSavedHeight(ChunkPos chunkPos, long seed, PiecesContainer saved, CallbackInfoReturnable<PiecesContainer> cir) {
		if (!saved.isEmpty()) {
			BuriedMonuments.BASE.set(saved.pieces().getFirst().getBoundingBox().minY());
		}
	}

	@Inject(method = "regeneratePiecesAfterLoad", at = @At("RETURN"))
	private static void outercraft$madeAgain(ChunkPos chunkPos, long seed, PiecesContainer saved, CallbackInfoReturnable<PiecesContainer> cir) {
		BuriedMonuments.BASE.remove();
	}
}
