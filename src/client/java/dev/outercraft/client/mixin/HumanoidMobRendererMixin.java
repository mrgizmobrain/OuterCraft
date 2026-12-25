package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.world.entity.LivingEntity;

import dev.outercraft.client.pack.RocketPackLayer;
import dev.outercraft.item.RocketPackItem;
import dev.outercraft.pack.Engines;

/** Notes who wears a Rocket Pack, and what it is firing, for {@link RocketPackLayer}. (Of worn things the game itself only keeps those that armor is drawn for.) */
@Mixin(HumanoidMobRenderer.class)
abstract class HumanoidMobRendererMixin {
	@Inject(method = "extractHumanoidRenderState", at = @At("TAIL"))
	private static void outercraft$wornPack(LivingEntity entity, HumanoidRenderState state, float partialTicks, ItemModelResolver items, CallbackInfo ci) {
		state.setData(RocketPackLayer.WORN, RocketPackItem.worn(entity).isEmpty() ? null : Engines.firing(entity));
	}
}
