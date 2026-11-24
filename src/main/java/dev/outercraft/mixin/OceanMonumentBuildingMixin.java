package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.structures.OceanMonumentPieces;

import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.worldgen.BuriedMonuments;

/**
 * An ocean monument sunk in a frozen world's buried sea (see {@link BuriedMonuments}): its base goes
 * at the height set while it is made, not the game's fixed 39 (its rooms are all laid out from there);
 * and in the universe its water reaches only as high over the base as it would over the game's own
 * (to the buried sea's line), not up to the world's sea level, which would flood or carve out a shaft
 * through the crust over it.
 */
@Mixin(OceanMonumentPieces.MonumentBuilding.class)
abstract class OceanMonumentBuildingMixin {
	@ModifyConstant(method = "<init>(Lnet/minecraft/util/RandomSource;IILnet/minecraft/core/Direction;)V", constant = @Constant(intValue = 39))
	private static int outercraft$baseAtTheBuriedSea(int game) {
		return BuriedMonuments.baseY(game);
	}

	@ModifyExpressionValue(method = "postProcess", at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I", ordinal = 0))
	private int outercraft$waterToTheBuriedSea(int game, @Local(argsOnly = true) WorldGenLevel level) {
		return UniverseDimension.is(level.getLevel()) ? ((StructurePiece) (Object) this).getBoundingBox().minY() + BuriedMonuments.WATER_OVER_BASE : game;
	}
}
