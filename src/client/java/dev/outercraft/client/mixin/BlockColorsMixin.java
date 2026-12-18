package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.color.block.BlockColors;

import dev.outercraft.client.render.PlanetTints;

/**
 * Phase 8e: the plants the game gives fixed tints, not their biome's (birch and spruce leaves, lily pads), tinted by the
 * world they are on like the rest ({@link PlanetTints.Fixed}), as the game's block colors are made.
 */
@Mixin(BlockColors.class)
abstract class BlockColorsMixin {
	@Inject(method = "createDefault", at = @At("RETURN"))
	private static void outercraft$tintFixedByWorld(CallbackInfoReturnable<BlockColors> cir) {
		PlanetTints.tintFixed(cir.getReturnValue());
	}
}
