package dev.outercraft.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

import dev.outercraft.universe.UniverseDimension;

/**
 * A player hurt by something that does not push them (burning, a fall, a crash, magic) keeps moving
 * as they were. The game sends the server's own copy of a hurt player's velocity back to their client,
 * which drives their movement; that copy is stale, and just after crossing between space and a body's
 * face it can be in the other frame's axes. So a player coming in fast through a planet's air was
 * flung off in some unrelated direction the moment the re-entry fire first burned them. In the
 * universe dimension that sending is left out for hurts without knockback; hurts that do push (a hit,
 * an explosion's shove comes separately) still send the push.
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityHurtMixin {
	@WrapOperation(method = "hurtServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;markHurt()V"))
	private void outercraft$keepOwnMotion(LivingEntity self, Operation<Void> original, @Local(argsOnly = true) ServerLevel level, @Local(argsOnly = true) DamageSource source) {
		if (self instanceof ServerPlayer && source.is(DamageTypeTags.NO_KNOCKBACK) && UniverseDimension.is(level)) {
			return;
		}

		original.call(self);
	}
}
