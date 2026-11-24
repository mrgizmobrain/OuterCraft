package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.BonemealSource;
import net.minecraft.world.level.block.BonemealableFeaturePlacerBlock;
import net.minecraft.world.level.block.GrassBlock;
import net.minecraft.world.level.block.state.BlockState;

import dev.outercraft.environment.Terraforming;

/**
 * Bone meal bringing up flowers and grass round a grass block, or moss round a moss block, counts a
 * little toward terraforming the world it is used on ({@link Terraforming}).
 */
@Mixin({GrassBlock.class, BonemealableFeaturePlacerBlock.class})
abstract class BloomMixin {
	@Inject(method = "performBonemeal", at = @At("TAIL"))
	private void outercraft$bloomed(ServerLevel level, RandomSource random, BlockPos pos, BlockState state, BonemealSource source, CallbackInfo ci) {
		Terraforming.grew(level, pos, Terraforming.Growth.BLOOM);
	}
}
