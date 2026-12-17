package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.portal.TeleportTransition;

import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.GalaxyArrival;

/**
 * Another galaxy's End portals (Phase 7f): the exit portal in its End, once its dragon is dead, leads on into the galaxy,
 * to its living world; the frame in its living world's moon's core leads back to its End. Home's are the game's own.
 */
@Mixin(EndPortalBlock.class)
abstract class EndPortalBlockMixin {
	@Inject(method = "getPortalDestination", at = @At("HEAD"), cancellable = true)
	private void outercraft$inItsGalaxy(ServerLevel currentLevel, Entity entity, BlockPos portalEntryPos, CallbackInfoReturnable<TeleportTransition> cir) {
		Galaxies.Place place = Galaxies.place(currentLevel.dimension());

		if (place == null || place.galaxy() == 0) {
			return;
		}

		TeleportTransition way = switch (place.part()) {
			case END -> GalaxyArrival.intoGalaxy(currentLevel, place.galaxy());
			case UNIVERSE -> GalaxyArrival.intoEnd(currentLevel, place.galaxy());
			case NETHER -> null;
		};

		if (way != null) {
			cir.setReturnValue(way);
		}
	}
}
