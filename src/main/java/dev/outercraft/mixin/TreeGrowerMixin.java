package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

import dev.outercraft.environment.Terraforming;

/**
 * A tree grown from a sapling counts toward terraforming the world it grows on ({@link Terraforming}):
 * a big one from four saplings as four. Every sapling grows through here, by itself or with bone meal,
 * and so do azaleas and mangrove propagules.
 */
@Mixin(TreeGrower.class)
abstract class TreeGrowerMixin {
	@WrapOperation(method = "growTree", at = @At(value = "INVOKE", ordinal = 0, target = PLACE))
	private boolean outercraft$bigTreeGrew(Feature feature, WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos pos, Operation<Boolean> original) {
		return counted(original.call(feature, level, generator, random, pos), level, pos, Terraforming.Growth.BIG_TREE);
	}

	@WrapOperation(method = "growTree", at = @At(value = "INVOKE", ordinal = 1, target = PLACE))
	private boolean outercraft$treeGrew(Feature feature, WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos pos, Operation<Boolean> original) {
		return counted(original.call(feature, level, generator, random, pos), level, pos, Terraforming.Growth.TREE);
	}

	@Unique
	private static boolean counted(boolean grew, WorldGenLevel level, BlockPos pos, Terraforming.Growth growth) {
		if (grew && level instanceof ServerLevel serverLevel) {
			Terraforming.grew(serverLevel, pos, growth);
		}

		return grew;
	}

	@Unique
	private static final String PLACE = "Lnet/minecraft/world/level/levelgen/feature/Feature;place(Lnet/minecraft/world/level/WorldGenLevel;"
			+ "Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;)Z";
}
