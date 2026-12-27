package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;

import dev.outercraft.interact.RoundReach;
import dev.outercraft.interact.SeamInteraction;
import dev.outercraft.physics.SpacePhysics;
import dev.outercraft.universe.Frame;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * A server with flying disabled kicks players who stay in the air without falling. Someone coasting
 * in orbit is doing exactly that, legitimately; so may someone who stands at an edge of a planet they have drawn as a ball, by the
 * world's maps. Nor is going faster than the game allows, out in space.
 * And hitting a mob across a cube edge knocks it the right way.
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin {
	@Shadow
	public ServerPlayer player;

	@Shadow
	private boolean clientIsFloating;

	@Inject(method = "tick", at = @At("HEAD"))
	private void outercraft$orbitingIsNotCheating(CallbackInfo ci) {
		if (clientIsFloating && (SpacePhysics.blendOf(player) > 0 || RoundReach.isByAnEdge(player))) {
			clientIsFloating = false;
		}
	}

	/**
	 * Out in space and in weightless clusters there is no top speed (only fuel), so the game's check for
	 * players moving too quickly (about 10 blocks a tick) does not apply there.
	 */
	@Inject(method = "shouldCheckPlayerMovement", at = @At("HEAD"), cancellable = true)
	private void outercraft$noSpeedLimitInSpace(boolean isFallFlying, CallbackInfoReturnable<Boolean> cir) {
		if (UniverseDimension.is(player.level())) {
			Frame frame = Universe.layout().frameAt(player.getX(), player.getY(), player.getZ());

			if (frame != null && !frame.isFace() || Interstellar.isIn(player.getX(), player.getY(), player.getZ())) {
				cir.setReturnValue(false);
			}
		}
	}

	/** A hit across a cube edge knocks the mob back the way the player looks, as seen on the mob's face. */
	@WrapOperation(method = "handleAttack", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;attack(Lnet/minecraft/world/entity/Entity;)V"))
	private void outercraft$hitAcrossFaces(ServerPlayer attacker, Entity target, Operation<Void> original) {
		if (!UniverseDimension.is(attacker.level())) {
			original.call(attacker, target);
			return;
		}

		SeamInteraction.seenFrom(attacker, target.blockPosition(), () -> {
			original.call(attacker, target);
			return null;
		});
	}
}
