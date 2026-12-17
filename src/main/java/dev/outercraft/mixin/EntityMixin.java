package dev.outercraft.mixin;

import java.util.ArrayList;
import java.util.List;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import dev.outercraft.physics.CrossFrameCollision;
import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Adds neighboring planet faces' blocks to the things an entity collides with while moving, and
 * swaps in orbital gravity for items, arrows and other non-living things high above a body. In space,
 * where there are no blocks, long moves do not look for any.
 */
@Mixin(Entity.class)
abstract class EntityMixin {
	@WrapMethod(method = "applyGravity")
	private void outercraft$orbitalGravity(Operation<Void> original) {
		SpacePhysics.applyGravity((Entity) (Object) this, () -> original.call());
	}

	/**
	 * Space plots and interstellar space lie far above the highest a block can be, so nothing is ever there to bump into; a
	 * long move through one skips looking for blocks along the way, which at the speeds space allows
	 * would mean looking through millions of cells every tick.
	 */
	@WrapOperation(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Entity;collide(Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 outercraft$nothingToHitInSpace(Entity self, Vec3 movement, Operation<Vec3> original) {
		if (movement.lengthSqr() > LONG_MOVE * LONG_MOVE && UniverseDimension.is(self.level())
				&& (Universe.layout().spaceBodyAt(self.getBlockX(), self.getBlockY(), self.getBlockZ()) != null || dev.outercraft.universe.Interstellar.isIn(self.getX(), self.getY(), self.getZ()))) {
			return movement;
		}

		return original.call(self, movement);
	}

	/**
	 * Between the stars the world's whole height is space, below the lowest block too (Phase 7c.3): nothing there has
	 * fallen out of the world.
	 */
	@Inject(method = "checkBelowWorld", at = @At("HEAD"), cancellable = true)
	private void outercraft$noVoidBetweenTheStars(CallbackInfo ci) {
		Entity self = (Entity) (Object) this;

		if (dev.outercraft.universe.Interstellar.isIn(self.getX(), self.getY(), self.getZ()) && UniverseDimension.is(self.level())) {
			ci.cancel();
		}
	}

	/** Moves longer than this, in blocks, are long. */
	@Unique
	private static final double LONG_MOVE = 4;

	@Inject(
			method = "collectCollidersIgnoringWorldBorder(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/Level;Ljava/util/List;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;",
			at = @At("RETURN"),
			cancellable = true)
	private static void outercraft$addNeighboringFaceBlocks(Entity source, Level level, List<VoxelShape> entityColliders, AABB boundingBox, CallbackInfoReturnable<List<VoxelShape>> cir) {
		if (!UniverseDimension.is(level)) {
			return;
		}

		List<VoxelShape> extra = new ArrayList<>(0);
		CrossFrameCollision.collect(level, dev.outercraft.universe.UniverseDimension.of(level), boundingBox, extra);

		if (!extra.isEmpty()) {
			extra.addAll(cir.getReturnValue());
			cir.setReturnValue(extra);
		}
	}
}
