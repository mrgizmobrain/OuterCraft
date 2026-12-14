package dev.outercraft.mixin;

import java.util.Optional;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.portal.PortalShape;

/**
 * No Nether portals (Phase 7d): the stars are the only way into the Nether. A frame of obsidian never
 * lights; flint and steel and fire charges make plain fire in it.
 */
@Mixin(PortalShape.class)
abstract class NoNetherPortalsMixin {
	@Inject(method = "findEmptyPortalShape", at = @At("HEAD"), cancellable = true)
	private static void outercraft$neverLights(LevelAccessor level, BlockPos pos, Direction.Axis axis, CallbackInfoReturnable<Optional<PortalShape>> cir) {
		cir.setReturnValue(Optional.empty());
	}
}
