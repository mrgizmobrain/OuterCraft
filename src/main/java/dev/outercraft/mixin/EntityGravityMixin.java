package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.world.entity.Entity;

import dev.outercraft.physics.BodyGravity;

/** Each body pulls with its own strength (see {@link BodyGravity}); worked out the same way on clients and the server. */
@Mixin(Entity.class)
abstract class EntityGravityMixin {
	@Inject(method = "getGravity", at = @At("RETURN"), cancellable = true)
	private void outercraft$gravityOfTheBody(CallbackInfoReturnable<Double> cir) {
		double gravity = cir.getReturnValueD();

		if (gravity != 0) {
			Entity self = (Entity) (Object) this;
			double factor = dev.outercraft.nether.NetherLayers.is(self.level()) ? dev.outercraft.nether.NetherLayers.gravityAt(self.getY(), self.getZ())
					: BodyGravity.factorAt(self.level(), self.getX(), self.getY(), self.getZ());
			cir.setReturnValue(gravity * factor);
		}
	}
}
