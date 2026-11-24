package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraftSounds;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.ThinAir;
import dev.outercraft.physics.Weightless;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * <ul>
 *   <li>"Is this block within reach?" for a block on a neighboring planet face: measured from where
 *       the player's eyes would be in that face's map, not across the thousands of blocks between the
 *       maps. Covers breaking, placing, picking and keeping a chest open.</li>
 *   <li>A turtle shell keeps topping up Water Breathing while your head is out of water. Where there
 *       is no air to breathe your head counts as under, so it gives its usual few seconds and no more; and out of
 *       air there, what you hear is your suit leaking ({@link OuterCraftSounds#SUIT_LEAK}).</li>
 *   <li>In thin air, what makes a player hungrier makes them breathe harder ({@link ThinAir}).</li>
 * </ul>
 */
@Mixin(Player.class)
abstract class PlayerMixin {
	@ModifyExpressionValue(
			method = "isWithinBlockInteractionRange",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;getEyePosition()Lnet/minecraft/world/phys/Vec3;"))
	private Vec3 outercraft$reachAcrossFaces(Vec3 eye, BlockPos pos, double buffer) {
		return UniverseDimension.is(((Player) (Object) this).level()) ? Seams.mapInto(eye, pos.getX(), pos.getZ()) : eye;
	}

	@ModifyExpressionValue(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;isEyeInFluid(Lnet/minecraft/tags/TagKey;)Z"))
	private boolean outercraft$noTurtleAirInSpace(boolean underwater) {
		return underwater || LocalAir.cannotBreathe((Player) (Object) this);
	}

	/** In thin air, whatever makes a player hungrier (jumping, fighting, mining, being hurt) costs air too ({@link ThinAir#tired}). */
	@Inject(method = "causeFoodExhaustion", at = @At("HEAD"))
	private void outercraft$outOfBreath(float exhaustion, CallbackInfo ci) {
		ThinAir.tired((Player) (Object) this, exhaustion);
	}

	/** Out of air where there is none, what you hear is your suit losing what it had, not drowning. */
	@Inject(method = "getHurtSound", at = @At("HEAD"), cancellable = true)
	private void outercraft$suitLeaks(DamageSource source, CallbackInfoReturnable<SoundEvent> cir) {
		if (source.is(LocalAir.NO_AIR)) {
			cir.setReturnValue(OuterCraftSounds.SUIT_LEAK);
		}
	}

	/** Weightless, there is nothing to stand on, so mining is not slowed for being off the ground. */
	@ModifyExpressionValue(method = "getDestroySpeed", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;onGround()Z"))
	private boolean outercraft$noSlowMiningWhereWeightless(boolean onGround) {
		return onGround || Weightless.of((Player) (Object) this);
	}

	/**
	 * Weightless, a player floats curled up small: the game's crawling body, a cube 0.6 blocks across,
	 * which fits however they are turned.
	 */
	@Inject(method = "getDesiredPose", at = @At("HEAD"), cancellable = true)
	private void outercraft$floatWhereWeightless(CallbackInfoReturnable<Pose> cir) {
		Player self = (Player) (Object) this;

		if (!self.isSleeping() && !self.isFallFlying() && !self.getAbilities().flying && !self.isSpectator() && Weightless.of(self)) {
			cir.setReturnValue(Pose.SWIMMING);
		}
	}
}
