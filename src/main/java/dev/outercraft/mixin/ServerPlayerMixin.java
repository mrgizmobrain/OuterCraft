package dev.outercraft.mixin;

import com.mojang.datafixers.util.Either;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.environment.SkyContext;
import dev.outercraft.physics.SpacePhysics;

/**
 * Whether you may go to bed depends on whether it is night where the bed is, not somewhere else in the
 * universe. And being hurt while flying freely keeps your momentum.
 */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
	/** Anything faster than this, in blocks a tick, is a jump between maps (thousands of blocks apart), not flight. */
	@Unique
	private static final double FASTEST_FLIGHT = 1000;

	/**
	 * While a player is run, "is it bright outside?" (which wakes a sleeper) is asked of their own sky:
	 * players are run apart from other entities (whose sky is set in {@code ServerLevelMixin}), and
	 * otherwise were asked of Cradle's top face, waking anyone asleep on another face while it was day.
	 */
	@Inject(method = "doTick", at = @At("HEAD"))
	private void outercraft$ownSky(CallbackInfo ci) {
		ServerPlayer self = (ServerPlayer) (Object) this;
		SkyContext.set(self.level(), self.position());
	}

	@Inject(method = "doTick", at = @At("RETURN"))
	private void outercraft$ownSkyDone(CallbackInfo ci) {
		SkyContext.set(((ServerPlayer) (Object) this).level(), null);
	}

	@Inject(method = "startSleepInBed", at = @At("HEAD"))
	private void outercraft$nightAtTheBed(AbstractBedBlock bed, BlockState state, BedRule rule, BlockPos pos,
			CallbackInfoReturnable<Either<Player.BedSleepingProblem, Unit>> cir) {
		SkyContext.set(((ServerPlayer) (Object) this).level(), Vec3.atCenterOf(pos));
	}

	@Inject(method = "startSleepInBed", at = @At("RETURN"))
	private void outercraft$nightAtTheBedDone(AbstractBedBlock bed, BlockState state, BedRule rule, BlockPos pos,
			CallbackInfoReturnable<Either<Player.BedSleepingProblem, Unit>> cir) {
		SkyContext.set(((ServerPlayer) (Object) this).level(), null);
	}

	/**
	 * Most kinds of harm send the player the speed the server has for them, plus any knockback. Only a
	 * player's own game moves them, so on the server that speed has long since died away, and on the
	 * ground nobody notices. Flying freely (in space, high up, or weightless) it would stop them dead,
	 * so it is first set to how they have really been moving.
	 */
	@Inject(method = "hurtServer", at = @At("HEAD"))
	private void outercraft$keepMomentum(ServerLevel level, DamageSource source, float damage, CallbackInfoReturnable<Boolean> cir) {
		ServerPlayer self = (ServerPlayer) (Object) this;
		Vec3 moving = self.getKnownMovement();

		if (moving.lengthSqr() < FASTEST_FLIGHT * FASTEST_FLIGHT && SpacePhysics.blendOf(self) > 0) {
			self.setDeltaMovement(moving);
		}
	}
}
