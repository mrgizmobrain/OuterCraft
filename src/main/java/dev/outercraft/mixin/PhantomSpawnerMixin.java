package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.PhantomSpawner;

import dev.outercraft.environment.LocalSky;
import dev.outercraft.universe.UniverseDimension;

/** Phantoms come for sleepless players only where it is night. */
@Mixin(PhantomSpawner.class)
abstract class PhantomSpawnerMixin {
	/** Darkest sky over any player, so the per-player check below gets a chance to run. */
	@WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getSkyDarken()I"))
	private int outercraft$darkestOverAnyPlayer(ServerLevel level, Operation<Integer> original) {
		if (!UniverseDimension.is(level)) {
			return original.call(level);
		}

		int darkest = 0;

		for (ServerPlayer player : level.players()) {
			darkest = Math.max(darkest, LocalSky.darkenAt(level, player.position()));
		}

		return darkest;
	}

	/** Players under a daytime sky are passed over, as spectators are. */
	@ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;isSpectator()Z"))
	private boolean outercraft$skipPlayersInDaylight(boolean spectator, @Local(argsOnly = true) ServerLevel level, @Local ServerPlayer player) {
		return spectator || UniverseDimension.is(level) && LocalSky.darkenAt(level, player.position()) < 5;
	}
}
