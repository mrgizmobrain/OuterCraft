package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.clock.ClockTimeMarker;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.entity.Entity;

import dev.outercraft.environment.LocalWeather;
import dev.outercraft.environment.NightSkip;
import dev.outercraft.environment.SkyContext;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * In the universe:
 * <ul>
 *   <li>particles made by the server reach players who are close by on a neighboring planet face;</li>
 *   <li>while an entity is ticked, "is it bright outside?" is answered for where it is;</li>
 *   <li>sleeping through the night fast-forwards the solar system to sunrise on the sleepers' faces;</li>
 *   <li>snow only settles on planets.</li>
 * </ul>
 */
@Mixin(ServerLevel.class)
abstract class ServerLevelMixin {
	@ModifyExpressionValue(
			method = "sendParticles(Lnet/minecraft/server/level/ServerPlayer;ZDDDLnet/minecraft/network/protocol/Packet;)Z",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;blockPosition()Lnet/minecraft/core/BlockPos;"))
	private BlockPos outercraft$particlesAcrossFaces(BlockPos playerPos, ServerPlayer player, boolean overrideLimiter, double x, double y, double z, Packet<?> packet) {
		return UniverseDimension.is((ServerLevel) (Object) this) ? BlockPos.containing(Seams.mapInto(player.position(), x, z)) : playerPos;
	}

	@Inject(method = "tickNonPassenger", at = @At("HEAD"))
	private void outercraft$skyOfTheEntity(Entity entity, CallbackInfo ci) {
		SkyContext.set((ServerLevel) (Object) this, entity.position());
	}

	@Inject(method = "tickNonPassenger", at = @At("RETURN"))
	private void outercraft$skyOfTheEntityDone(Entity entity, CallbackInfo ci) {
		SkyContext.set((ServerLevel) (Object) this, null);
	}

	@WrapOperation(method = "tick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/clock/ServerClockManager;moveToTimeMarker(Lnet/minecraft/core/Holder;Lnet/minecraft/resources/ResourceKey;)Lnet/minecraft/world/clock/ServerClockManager$MoveResult;"))
	private ServerClockManager.MoveResult outercraft$sleepUntilSunrise(ServerClockManager clocks, Holder<WorldClock> clock, ResourceKey<ClockTimeMarker> marker,
			Operation<ServerClockManager.MoveResult> original) {
		ServerLevel self = (ServerLevel) (Object) this;

		if (UniverseDimension.is(self)) {
			NightSkip.run(self);
		}

		return original.call(clocks, clock, marker);
	}

	@WrapOperation(method = "tickPrecipitation", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;isRaining()Z"))
	private boolean outercraft$snowOnlyOnPlanets(ServerLevel level, Operation<Boolean> original, @Local(argsOnly = true) BlockPos pos) {
		return original.call(level) && (!UniverseDimension.is(level) || LocalWeather.precipitates(pos.getX() + 0.5, pos.getZ() + 0.5));
	}
}
