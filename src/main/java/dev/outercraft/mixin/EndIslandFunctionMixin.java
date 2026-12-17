package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.world.level.levelgen.densityfunction.generator.EndIslandFunction;
import net.minecraft.world.level.levelgen.synth.SimplexNoise;

import dev.outercraft.galaxy.GalaxyIslands;

/** Each other galaxy's island among the End's outer islands (see {@link GalaxyIslands}). */
@Mixin(EndIslandFunction.class)
abstract class EndIslandFunctionMixin {
	@Inject(method = "getHeightValue", at = @At("RETURN"), cancellable = true)
	private static void outercraft$galaxyIslands(SimplexNoise islandNoise, int sectionX, int sectionZ, CallbackInfoReturnable<Float> cir) {
		float island = GalaxyIslands.height(sectionX, sectionZ);

		if (island > cir.getReturnValueF()) {
			cir.setReturnValue(island);
		}
	}
}
