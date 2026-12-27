package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.interact.Tethers;

/** A fishing line over an edge of a planet stays out, and what is on it comes in along the ground (see {@link Tethers}). */
@Mixin(FishingHook.class)
abstract class FishingHookMixin {
	@WrapOperation(method = "shouldStopFishing", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/projectile/FishingHook;distanceToSqr(Lnet/minecraft/world/entity/Entity;)D"))
	private double outercraft$overAnEdge(FishingHook self, Entity owner, Operation<Double> original) {
		Vec3 seen = Tethers.seen(self, owner);
		return seen == null ? original.call(self, owner) : self.distanceToSqr(seen);
	}

	/** From the hook to who holds the line; null where the game has it right. */
	@Unique
	private Vec3 outercraft$way() {
		FishingHook self = (FishingHook) (Object) this;
		Entity owner = self.getOwner();
		Vec3 seen = owner == null ? null : Tethers.seen(self, owner);
		return seen == null ? null : seen.subtract(self.position());
	}

	/** What is caught flies over by the game's own arc. (As if they had thrown it themselves: it goes over the edge as that does.) */
	@WrapOperation(method = "retrieve", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/item/ItemEntity;setDeltaMovement(DDD)V"))
	private void outercraft$catchOverAnEdge(ItemEntity caught, double x, double y, double z, Operation<Void> original) {
		Vec3 way = outercraft$way();

		if (way == null) {
			original.call(caught, x, y, z);
			return;
		}

		caught.setThrower(((FishingHook) (Object) this).getOwner());
		original.call(caught, way.x * 0.1, way.y * 0.1 + Math.sqrt(way.length()) * 0.08, way.z * 0.1);
	}

	@WrapOperation(method = "pullEntity", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;scale(D)Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 outercraft$pullOverAnEdge(Vec3 way, double by, Operation<Vec3> original) {
		Vec3 along = outercraft$way();
		return original.call(along == null ? way : along, by);
	}
}
