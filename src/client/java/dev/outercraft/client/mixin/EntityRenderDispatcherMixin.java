package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.FishingHookRenderState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.projectile.FishingHook;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.client.round.RoundThings;
import dev.outercraft.universe.UniverseDimension;

/** A lead or a fishing line is drawn to where the one who holds it is seen, over an edge of a planet too, not to the place they have in another face's map. */
@Mixin(EntityRenderDispatcher.class)
abstract class EntityRenderDispatcherMixin {
	@Inject(method = "extractEntity", at = @At("RETURN"))
	private void outercraft$tiedToWhoHoldsIt(Entity entity, float partialTicks, CallbackInfoReturnable<EntityRenderState> cir) {
		EntityRenderState state = cir.getReturnValue();
		Entity holder = state.leashStates != null && entity instanceof Leashable tied ? tied.getLeashHolder() : entity instanceof FishingHook hook ? hook.getPlayerOwner() : null;

		if (holder == null || !UniverseDimension.is(entity.level())) {
			return;
		}

		if (state.leashStates != null) {
			for (EntityRenderState.LeashState lead : state.leashStates) {
				lead.end = RoundThings.tied(entity, holder, lead.end, partialTicks);
			}
		}

		if (state instanceof FishingHookRenderState line) {
			Vec3 from = entity.getPosition(partialTicks).add(0, 0.25, 0);
			line.lineOriginOffset = RoundThings.tied(entity, holder, from.add(line.lineOriginOffset), partialTicks).subtract(from);
		}
	}
}
