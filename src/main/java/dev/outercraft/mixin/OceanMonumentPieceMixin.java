package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;

import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.BuriedMonuments;

/**
 * Every room of an ocean monument fills itself with water below the sea level and air above it; a
 * monument sunk in a frozen world's buried sea takes that sea's level (see {@link BuriedMonuments}),
 * not the world's, which is the planets' surface far above.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.structure.structures.OceanMonumentPieces$OceanMonumentPiece")
abstract class OceanMonumentPieceMixin {
	@WrapOperation(method = "generateWaterBox", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/WorldGenLevel;getSeaLevel()I"))
	private int outercraft$theBuriedSeasLevel(WorldGenLevel level, Operation<Integer> original) {
		if (UniverseDimension.is(level.getLevel())) {
			BoundingBox box = ((StructurePiece) (Object) this).getBoundingBox();
			Integer sea = BuriedMonuments.seaLevel(box.getCenter().getX(), box.getCenter().getZ());

			if (sea != null) {
				return sea;
			}
		}

		return original.call(level);
	}
}
