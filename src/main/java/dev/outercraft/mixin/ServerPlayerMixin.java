package dev.outercraft.mixin;

import com.mojang.datafixers.util.Either;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.environment.SkyContext;

/** Whether you may go to bed depends on whether it is night where the bed is, not somewhere else in the universe. */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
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
}
