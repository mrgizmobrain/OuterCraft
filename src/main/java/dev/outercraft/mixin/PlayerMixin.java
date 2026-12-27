package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.OuterCraftSounds;
import dev.outercraft.environment.LocalAir;
import dev.outercraft.environment.RoomPull;
import dev.outercraft.environment.ThinAir;
import dev.outercraft.interact.RoundReach;
import dev.outercraft.physics.Weightless;
import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * <ul>
 *   <li>"Is this block within reach?" for a block on a neighboring planet face: measured from where
 *       the player's eyes would be in that face's map, not across the thousands of blocks between the
 *       maps. Covers breaking, placing, picking and keeping a chest open. Entities likewise: hitting and using them. For a player
 *       who has the planet drawn as a ball: as far as it looks to them ({@link RoundReach}).</li>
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
		Player self = (Player) (Object) this;

		if (!UniverseDimension.is(self.level())) {
			return eye;
		}

		Vec3 round = RoundReach.eyeBy(self, eye, Vec3.atCenterOf(pos));
		return round != null ? round : Seams.mapInto(eye, pos.getX(), pos.getY(), pos.getZ());
	}

	/** "Is this entity within reach?" for one on a neighboring planet face: its box as seen from the player's face. Covers hitting and using it. */
	@ModifyVariable(method = "isWithinEntityInteractionRange(Lnet/minecraft/world/phys/AABB;D)Z", at = @At("HEAD"), argsOnly = true)
	private AABB outercraft$reachEntitiesAcrossFaces(AABB box) {
		Player self = (Player) (Object) this;

		if (!UniverseDimension.is(self.level())) {
			return box;
		}

		Vec3 eye = self.getEyePosition(), round = RoundReach.eyeBy(self, eye, box.getCenter());
		return round != null ? box.move(eye.subtract(round)) : Seams.mapBoxInto(box, eye);
	}

	@ModifyVariable(method = "isWithinAttackRange", at = @At("HEAD"), argsOnly = true)
	private AABB outercraft$attackAcrossFaces(AABB box) {
		return outercraft$reachEntitiesAcrossFaces(box);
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
	 * Weightless, sneaking presses the player to rock ({@link Weightless#move}) instead of keeping them from
	 * stepping off a block's edge, as it does on the ground: that held them back from going round the edge of
	 * the face they lay on (found on 2026-12-02, over the edge of a block's top, where "down" is the game's).
	 */
	@Inject(method = "isStayingOnGroundSurface", at = @At("HEAD"), cancellable = true)
	private void outercraft$noEdgeStopWhereWeightless(CallbackInfoReturnable<Boolean> cir) {
		if (Weightless.of((Player) (Object) this)) {
			cir.setReturnValue(false);
		}
	}

	/**
	 * Weightless, a player floats curled up small: the game's crawling body, a cube 0.6 blocks across,
	 * which fits however they are turned. So does one being pulled out of a room through a hole a block
	 * across ({@link RoomPull}).
	 */
	@Inject(method = "getDesiredPose", at = @At("HEAD"), cancellable = true)
	private void outercraft$floatWhereWeightless(CallbackInfoReturnable<Pose> cir) {
		Player self = (Player) (Object) this;

		if (!self.isSleeping() && !self.isFallFlying() && !self.getAbilities().flying && !self.isSpectator() && (Weightless.of(self) || RoomPull.squeezed(self))) {
			cir.setReturnValue(Pose.SWIMMING);
		}
	}
}
