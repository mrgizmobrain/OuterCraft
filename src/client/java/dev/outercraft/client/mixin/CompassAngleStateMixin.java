package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.properties.numeric.CompassAngleState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.item.ItemStack;

import dev.outercraft.client.item.CompassAim;

/** Compasses point across maps, layers and dimensions, and on a body's ground to its north pole (see {@link CompassAim}). */
@Mixin(CompassAngleState.class)
abstract class CompassAngleStateMixin {
	@Shadow
	@Final
	private CompassAngleState.CompassTarget compassTarget;

	@Shadow
	private float getRotationTowardsCompassTarget(ItemOwner owner, long time, BlockPos pos) {
		throw new AssertionError();
	}

	@Inject(method = "calculate", at = @At("HEAD"), cancellable = true)
	private void outercraft$acrossMaps(ItemStack stack, ClientLevel level, int seed, ItemOwner owner, CallbackInfoReturnable<Float> cir) {
		if (level == null || owner == null) {
			return;
		}

		// A plain compass on a body's ground: its north pole. Anywhere else, or a lodestone or recovery compass: its place.
		BlockPos aim = compassTarget == CompassAngleState.CompassTarget.SPAWN ? CompassAim.northPole(level, owner.position()) : null;

		if (aim == null) {
			GlobalPos target = compassTarget.get(level, stack, owner);
			aim = target == null ? null : CompassAim.toward(level, owner.position(), target);
		}

		if (aim != null) {
			cir.setReturnValue(getRotationTowardsCompassTarget(owner, level.getGameTime(), aim));
		}
	}
}
