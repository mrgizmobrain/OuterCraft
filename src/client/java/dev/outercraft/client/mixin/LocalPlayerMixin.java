package dev.outercraft.client.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.interact.SeamInteraction;

/** Lets the crosshair land on blocks of a neighbouring planet face. */
@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin {
	@ModifyReturnValue(method = "raycastHitResult", at = @At("RETURN"))
	private HitResult outercraft$pickAcrossFaces(HitResult original, float partialTicks, Entity cameraEntity) {
		LocalPlayer self = (LocalPlayer) (Object) this;
		Vec3 from = cameraEntity.getEyePosition(partialTicks);
		double range = self.blockInteractionRange();
		double nearest = original.getType() == HitResult.Type.MISS ? range * range : original.getLocation().distanceToSqr(from);
		return SeamInteraction.pick(self, from, cameraEntity.getViewVector(partialTicks), range, original, nearest);
	}
}
