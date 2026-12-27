package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import org.spongepowered.asm.mixin.Mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.round.RoundWalk;

/** Near the edges of a planet drawn as a ball the player goes as it is drawn (see {@link RoundWalk}). */
@Mixin(Entity.class)
abstract class EntityMoveMixin {
	@WrapMethod(method = "move")
	private void outercraft$overTheBall(MoverType type, Vec3 way, Operation<Void> original) {
		Entity self = (Entity) (Object) this;

		if (self.level().isClientSide()) {
			RoundWalk.move(self, way, go -> original.call(type, go));
		} else {
			original.call(type, way);
		}
	}
}
