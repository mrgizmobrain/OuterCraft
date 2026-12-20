package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;

import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.WorldScale;

/**
 * In a very tall universe (a big world), the server keeps fewer chunks round each player than it is
 * asked to (see {@link WorldScale#viewCap}): each of its chunks holds hundreds of sub-chunks. Clients
 * draw the planet's far model past them.
 */
@Mixin(ServerChunkCache.class)
abstract class ServerChunkCacheMixin {
	@Shadow
	@Final
	private ServerLevel level;

	/** Chunks loaded and finished between ticks, with the universe of their level's galaxy (Phase 7f). */
	@WrapMethod(method = "pollTask")
	private boolean outercraft$inItsGalaxy(Operation<Boolean> original) {
		Universe before = Universe.enter(Galaxies.universeOf(level));

		try {
			return original.call();
		} finally {
			Universe.leave(before);
		}
	}

	@ModifyVariable(method = "setViewDistance", at = @At("HEAD"), argsOnly = true)
	private int outercraft$shorterViewInTallWorlds(int distance) {
		return capped(distance);
	}

	@ModifyVariable(method = "setSimulationDistance", at = @At("HEAD"), argsOnly = true)
	private int outercraft$shorterRunInTallWorlds(int distance) {
		return capped(distance);
	}

	private int capped(int distance) {
		return UniverseDimension.is(level) ? Math.min(distance, WorldScale.viewCap(level.getHeight())) : distance;
	}
}
