package dev.outercraft.client.mixin.voxy;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.world.level.Level;

import me.cortex.voxy.commonImpl.WorldIdentifier;

import dev.outercraft.universe.UniverseDimension;

/**
 * Voxy is kept out of the universe. Its far terrain is built from each block's place in the level,
 * which for a cube planet is its place on a flat map of the faces: drawn as it is, the far terrain
 * would lie flat beyond each face's edge instead of folding round the planet, and sit in space where
 * the plots are. A level with no identifier is one Voxy leaves alone: it neither records its chunks
 * nor draws anything there (and shuts its renderer down on the way in).
 */
@Mixin(value = WorldIdentifier.class, remap = false)
public class WorldIdentifierMixin {
	@Inject(method = "of", at = @At("HEAD"), cancellable = true)
	private static void outercraft$notInTheUniverse(Level level, CallbackInfoReturnable<WorldIdentifier> cir) {
		if (level != null && UniverseDimension.is(level)) {
			cir.setReturnValue(null);
		}
	}
}
