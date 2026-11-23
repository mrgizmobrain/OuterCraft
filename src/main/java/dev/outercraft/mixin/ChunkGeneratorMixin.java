package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.placement.FeaturePlacer;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

import dev.outercraft.worldgen.UniverseChunkGenerator;

/** Planets get the game's biome decoration (trees, plants, springs) but their own ores (see {@link UniverseChunkGenerator#skipsFeature}). */
@Mixin(ChunkGenerator.class)
abstract class ChunkGeneratorMixin {
	@WrapOperation(method = "applyBiomeDecoration", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/levelgen/placement/FeaturePlacer;placeWithBiomeCheck(Lnet/minecraft/world/level/levelgen/placement/PlacedFeature;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;)Z"))
	private boolean outercraft$planetOresInstead(FeaturePlacer placer, PlacedFeature feature, RandomSource random, BlockPos origin, Operation<Boolean> original) {
		if ((Object) this instanceof UniverseChunkGenerator universe && universe.skipsFeature(feature, origin)) {
			return false;
		}

		return original.call(placer, feature, random, origin);
	}
}
