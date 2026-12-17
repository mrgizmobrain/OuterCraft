package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.network.PacketListener;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.universe.Universe;

/**
 * A player's packets, and the commands they type, are handled with the universe of the galaxy they are in as
 * {@link Universe#layout()} (Phase 7f: a server runs several galaxies at once).
 */
@Mixin(targets = "net.minecraft.network.PacketProcessor$ListenerAndPacket")
abstract class PacketProcessorMixin {
	@Shadow
	@Final
	private PacketListener listener;

	@Unique
	private Universe outercraft$before;

	@Inject(method = "handle", at = @At("HEAD"))
	private void outercraft$inTheirGalaxy(CallbackInfo info) {
		outercraft$before = listener instanceof ServerGamePacketListenerImpl game ? Universe.enter(Galaxies.universeOf(game.player.level())) : Universe.enter(null);
	}

	@Inject(method = "handle", at = @At("RETURN"))
	private void outercraft$outOfTheirGalaxy(CallbackInfo info) {
		Universe.leave(outercraft$before);
	}
}
