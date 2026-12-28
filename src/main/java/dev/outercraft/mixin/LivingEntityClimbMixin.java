package dev.outercraft.mixin;

import java.util.Optional;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import dev.outercraft.handoff.Footing;
import dev.outercraft.physics.EdgeClimbing;

/** Ladders and vines that start one block up, right at a cube edge, can be taken hold of (see {@link EdgeClimbing}), and the next face's down in a shaft ({@link Footing#climbs}). */
@Mixin(LivingEntity.class)
abstract class LivingEntityClimbMixin {
	@Shadow
	private Optional<BlockPos> lastClimbablePos;

	@Inject(method = "onClimbable", at = @At("RETURN"), cancellable = true)
	private void outercraft$climbAtEdges(CallbackInfoReturnable<Boolean> cir) {
		LivingEntity self = (LivingEntity) (Object) this;

		if (cir.getReturnValueZ() || self.isSpectator() || self.isFallFlying()) {
			return;
		}

		BlockPos held = EdgeClimbing.heldAbove(self.level(), self.blockPosition());

		if (held == null && self instanceof Player player) {
			held = Footing.climbs(player);
		}

		if (held != null) {
			lastClimbablePos = Optional.of(held);
			cir.setReturnValue(true);
		}
	}
}
