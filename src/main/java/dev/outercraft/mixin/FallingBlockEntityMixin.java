package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.block.Block;

import dev.outercraft.nether.BlackHole;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Blocks the black hole tears up (Phase 7e) are pulled toward it on both sides, client and server alike, at the start
 * of each tick. The server tells clients where a falling block is only once a second, and clients move it themselves in
 * between: pulled only on the server, a client's guess drifted off and snapped back (asked about on 2026-12-15).
 *
 * <p>Near it their time runs slower (see {@link BlackHole#timeRate}): each tick they move only that share of their
 * speed, and are pulled only that share, so that they slow as they near it, as things falling in are seen to.
 */
@Mixin(FallingBlockEntity.class)
abstract class FallingBlockEntityMixin {
	/** This tick's share of time, and the speed it really has (its movement this tick is that much of it). */
	@Unique
	private double outercraft$rate = 1;

	@Inject(method = "tick", at = @At("HEAD"))
	private void outercraft$pulledByTheBlackHole(CallbackInfo ci) {
		FallingBlockEntity self = (FallingBlockEntity) (Object) this;
		outercraft$rate = 1;

		if (self.isNoGravity()) {
			double rate = BlackHole.timeRate(self);
			BlackHole.pullHere(self, rate);

			if (rate < 1) {
				outercraft$rate = rate;
				self.setDeltaMovement(self.getDeltaMovement().scale(rate));
			}
		}
	}

	/**
	 * Fallen past the seam between two faces, out of its face's map (which holds nothing there: the next face's ground
	 * is in that one's): set down in the cell above, the last it held, or dropped where it cannot be (2026-12-19).
	 */
	@Inject(method = "tick", at = @At("RETURN"))
	private void outercraft$setDownAtTheSeam(CallbackInfo ci) {
		FallingBlockEntity self = (FallingBlockEntity) (Object) this;

		if (self.isRemoved() || !(self.level() instanceof ServerLevel level) || !UniverseDimension.is(level)) {
			return;
		}

		BlockPos at = self.blockPosition();

		if (Universe.layout().bodyAt(at.getX(), at.getZ()) == null || Seams.holdsCell(at.getX(), at.getY(), at.getZ())) {
			return;
		}

		BlockPos above = at.above();

		if (Seams.holdsCell(above.getX(), above.getY(), above.getZ()) && level.getBlockState(above).canBeReplaced()) {
			level.setBlock(above, self.getBlockState(), Block.UPDATE_ALL);
		} else {
			self.spawnAtLocation(level, self.getBlockState().getBlock());
		}

		self.discard();
	}

	@Inject(method = "tick", at = @At("RETURN"))
	private void outercraft$itsOwnSpeedAgain(CallbackInfo ci) {
		if (outercraft$rate < 1) {
			FallingBlockEntity self = (FallingBlockEntity) (Object) this;
			self.setDeltaMovement(self.getDeltaMovement().scale(1 / outercraft$rate));
			outercraft$rate = 1;
		}
	}
}
