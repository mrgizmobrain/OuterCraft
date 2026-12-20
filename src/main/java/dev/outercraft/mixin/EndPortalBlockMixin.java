package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.InsideBlockEffectApplier;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.TeleportTransition;

import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.galaxy.GalaxyArrival;
import dev.outercraft.galaxy.GalaxyFights;

/**
 * Other galaxies' End portals (Phase 7f): the exit portal on a galaxy's island in home's End, once its dragon is dead,
 * leads on into the galaxy, to its living world; the frame in its living world's moon's core leads back to its island
 * (since 2026-12-17, when the galaxies' islands came into home's End). Home's are the game's own.
 */
@Mixin(EndPortalBlock.class)
abstract class EndPortalBlockMixin {
	/** A galaxy's exit portal in home's End leads into its galaxy at once: the game's credits are for home's own. */
	@Inject(method = "entityInside", at = @At("HEAD"), cancellable = true)
	private void outercraft$noCreditsAtGalaxies(BlockState state, Level level, BlockPos pos, Entity entity,
			InsideBlockEffectApplier effectApplier, boolean isPrecise, CallbackInfo ci) {
		if (level instanceof ServerLevel server && entity.canUsePortal(false) && GalaxyFights.portalGalaxy(server, pos) > 0) {
			entity.setAsInsidePortal((EndPortalBlock) (Object) this, pos);
			ci.cancel();
		}
	}

	@Inject(method = "getPortalDestination", at = @At("HEAD"), cancellable = true)
	private void outercraft$inItsGalaxy(ServerLevel currentLevel, Entity entity, BlockPos portalEntryPos, CallbackInfoReturnable<TeleportTransition> cir) {
		Galaxies.Place place = Galaxies.place(currentLevel.dimension());

		if (place == null) {
			return;
		}

		TeleportTransition way = null;

		if (place.galaxy() == 0 && place.part() == Galaxies.Part.END) {
			int galaxy = GalaxyFights.portalGalaxy(currentLevel, portalEntryPos);
			way = galaxy > 0 ? GalaxyArrival.intoGalaxy(currentLevel, galaxy) : null;
		} else if (place.galaxy() > 0 && place.part() == Galaxies.Part.UNIVERSE) {
			way = GalaxyArrival.intoEnd(currentLevel, place.galaxy());
		}

		if (way != null) {
			cir.setReturnValue(way);
		}
	}
}
