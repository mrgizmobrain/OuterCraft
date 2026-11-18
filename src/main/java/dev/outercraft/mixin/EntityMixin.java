package dev.outercraft.mixin;

import java.util.ArrayList;
import java.util.List;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import dev.outercraft.physics.CrossFrameCollision;
import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * Adds neighbouring planet faces' blocks to the things an entity collides with while moving, and
 * swaps in orbital gravity for items, arrows and other non-living things high above a body.
 */
@Mixin(Entity.class)
abstract class EntityMixin {
	@WrapMethod(method = "applyGravity")
	private void outercraft$orbitalGravity(Operation<Void> original) {
		SpacePhysics.applyGravity((Entity) (Object) this, () -> original.call());
	}

	@Inject(
			method = "collectCollidersIgnoringWorldBorder(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/level/Level;Ljava/util/List;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;",
			at = @At("RETURN"),
			cancellable = true)
	private static void outercraft$addNeighbouringFaceBlocks(Entity source, Level level, List<VoxelShape> entityColliders, AABB boundingBox, CallbackInfoReturnable<List<VoxelShape>> cir) {
		if (!UniverseDimension.is(level)) {
			return;
		}

		List<VoxelShape> extra = new ArrayList<>(0);
		CrossFrameCollision.collect(level, Universe.layout(), boundingBox, extra);

		if (!extra.isEmpty()) {
			extra.addAll(cir.getReturnValue());
			cir.setReturnValue(extra);
		}
	}
}
