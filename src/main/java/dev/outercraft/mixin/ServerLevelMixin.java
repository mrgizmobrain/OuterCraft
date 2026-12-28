package dev.outercraft.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.SleepStatus;
import net.minecraft.util.RandomSource;
import net.minecraft.world.clock.ClockTimeMarker;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.environment.LocalWeather;
import dev.outercraft.environment.NightSkip;
import dev.outercraft.environment.OpenSkyFreeze;
import dev.outercraft.environment.SkyContext;
import dev.outercraft.handoff.Footing;
import dev.outercraft.nether.BlackHole;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * In the universe:
 * <ul>
 *   <li>particles made by the server, and the cracks in a block being dug, reach players who are close by on a neighboring planet face;</li>
 *   <li>while an entity is ticked, "is it bright outside?" is answered for where it is;</li>
 *   <li>sleeping through the night fast-forwards the solar system to sunrise on the sleepers' faces;</li>
 *   <li>snow only settles on planets.</li>
 * </ul>
 */
@Mixin(ServerLevel.class)
abstract class ServerLevelMixin {
	/** Only players who could be asleep (in the dark on a planet's face) count toward enough asleep to skip the night (see {@link NightSkip#couldSleep}). */
	@WrapOperation(method = "updateSleepingPlayerList", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/SleepStatus;update(Ljava/util/List;)Z"))
	private boolean outercraft$onlyThoseInTheDark(SleepStatus status, List<ServerPlayer> players, Operation<Boolean> original) {
		ServerLevel self = (ServerLevel) (Object) this;

		if (!UniverseDimension.is(self)) {
			return original.call(status, players);
		}

		return original.call(status, players.stream().filter(player -> NightSkip.couldSleep(self, player)).toList());
	}

	@ModifyExpressionValue(
			method = "sendParticles(Lnet/minecraft/server/level/ServerPlayer;ZDDDLnet/minecraft/network/protocol/Packet;)Z",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;blockPosition()Lnet/minecraft/core/BlockPos;"))
	private BlockPos outercraft$particlesAcrossFaces(BlockPos playerPos, ServerPlayer player, boolean overrideLimiter, double x, double y, double z, Packet<?> packet) {
		return UniverseDimension.is((ServerLevel) (Object) this) ? BlockPos.containing(Seams.mapInto((ServerLevel) (Object) this, player.position(), x, y, z)) : playerPos;
	}

	@Inject(method = "destroyBlockProgress", at = @At("TAIL"))
	private void outercraft$cracksAcrossFaces(int id, BlockPos pos, int progress, CallbackInfo ci) {
		ServerLevel self = (ServerLevel) (Object) this;

		if (!UniverseDimension.is(self)) {
			return;
		}

		for (ServerPlayer player : self.players()) {
			Vec3 here = player.position(), mapped = Seams.mapInto(self, here, pos.getX(), pos.getY(), pos.getZ());

			// (As far as the game tells them to those on the same face, which it has.)
			if (player.getId() != id && mapped != here && mapped.distanceToSqr(pos.getX(), pos.getY(), pos.getZ()) < 32 * 32) {
				player.connection.send(new ClientboundBlockDestructionPacket(id, pos, progress));
			}
		}
	}

	/** Near the black hole, mobs are ticked only as often as their time runs (see BlackHole#ticksNow). */
	@WrapMethod(method = "tickNonPassenger")
	private void outercraft$slowerNearTheBlackHole(Entity entity, Operation<Void> original) {
		if (BlackHole.ticksNow(entity)) {
			original.call(entity);
		}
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

	/**
	 * The game's own freezing, of water under the sky in a cold biome: not on a frozen world terraformed all the way, which
	 * is warm enough for water to stay water (see {@link dev.outercraft.environment.OpenSkyFreeze#warmed}).
	 */
	@WrapOperation(method = "tickPrecipitation", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/biome/Biome;shouldFreeze(Lnet/minecraft/world/level/LevelReader;Lnet/minecraft/core/BlockPos;)Z"))
	private boolean outercraft$noFreezingOnWarmedWorlds(Biome biome, LevelReader reader, BlockPos at,
			Operation<Boolean> original) {
		ServerLevel level = (ServerLevel) (Object) this;
		return original.call(biome, reader, at) && !(UniverseDimension.is(level) && OpenSkyFreeze.warmed(at));
	}

	/** Copies of cells on a boundary only mirror their owner's (see {@link dev.outercraft.universe.SharedCells}): nothing ticks in them. */
	@Inject(method = "tickBlock", at = @At("HEAD"), cancellable = true)
	private void outercraft$copiesStill(BlockPos pos, Block type, CallbackInfo ci) {
		if (copy(pos)) {
			ci.cancel();
		}
	}

	/** (A piston kept in two maps would push in both, and a note block play twice.) */
	@Inject(method = "blockEvent", at = @At("HEAD"), cancellable = true)
	private void outercraft$copiesDoNotAct(BlockPos pos, Block block, int b0, int b1, CallbackInfo ci) {
		if (copy(pos)) {
			ci.cancel();
		}
	}

	@Inject(method = "tickFluid", at = @At("HEAD"), cancellable = true)
	private void outercraft$copiesStillWater(BlockPos pos, Fluid type, CallbackInfo ci) {
		if (copy(pos)) {
			ci.cancel();
		}
	}

	@WrapOperation(method = "tickChunk", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/block/state/BlockState;randomTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)V"))
	private void outercraft$copiesNotRandomlyTicked(BlockState state, ServerLevel level, BlockPos pos, RandomSource random,
			Operation<Void> original) {
		if (!copy(pos)) {
			original.call(state, level, pos, random);
		}
	}

	@WrapOperation(method = "tickChunk", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/material/FluidState;randomTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)V"))
	private void outercraft$copiesNotRandomlyTickedWater(FluidState state, ServerLevel level, BlockPos pos, RandomSource random,
			Operation<Void> original) {
		if (!copy(pos)) {
			original.call(state, level, pos, random);
		}
	}

	@Inject(method = "addFreshEntity", at = @At("HEAD"))
	private void outercraft$dropsByTheDigger(Entity entity, CallbackInfoReturnable<Boolean> cir) {
		Footing.drops(entity);
	}

	@Unique
	private boolean copy(BlockPos pos) {
		return UniverseDimension.is((ServerLevel) (Object) this) && Seams.isCopy(pos.getX(), pos.getY(), pos.getZ());
	}
}
