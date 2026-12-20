package dev.outercraft.mixin;

import java.util.function.BooleanSupplier;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.universe.Universe;

/**
 * Each level is ticked with the universe of its galaxy as {@link Universe#layout()} (Phase 7f: a server runs several
 * galaxies at once), what is ticked with it at its start and end included.
 */
@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
	@WrapOperation(method = "tickChildren", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;tick(Ljava/util/function/BooleanSupplier;)V"))
	private void outercraft$inItsGalaxy(ServerLevel level, BooleanSupplier haveTime, Operation<Void> original) {
		Universe before = Universe.enter(Galaxies.universeOf(level));

		try {
			original.call(level, haveTime);
		} finally {
			Universe.leave(before);
		}
	}
}
