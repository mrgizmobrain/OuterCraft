package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import dev.outercraft.physics.SpacePhysics;

/**
 * A server with flying disabled kicks players who stay in the air without falling. Someone coasting
 * in orbit is doing exactly that, legitimately.
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin {
	@Shadow
	public ServerPlayer player;

	@Shadow
	private boolean clientIsFloating;

	@Inject(method = "tick", at = @At("HEAD"))
	private void outercraft$orbitingIsNotCheating(CallbackInfo ci) {
		if (clientIsFloating && SpacePhysics.blendOf(player) > 0) {
			clientIsFloating = false;
		}
	}
}
