package dev.outercraft.mixin;

import java.util.List;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.universe.Seams;
import dev.outercraft.universe.UniverseDimension;

/**
 * Sounds and block effects are sent to players within some distance of where they happen. This also
 * sends them to players who are physically that close but standing on another face of the planet.
 */
@Mixin(PlayerList.class)
abstract class PlayerListMixin {
	@Shadow
	@Final
	private List<ServerPlayer> players;

	@Inject(method = "broadcast", at = @At("TAIL"))
	private void outercraft$broadcastAcrossFaces(@Nullable Player except, double x, double y, double z, double range, ResourceKey<Level> dimension, Packet<?> packet, CallbackInfo ci) {
		for (int i = 0; i < players.size(); i++) {
			ServerPlayer player = players.get(i);

			if (player == except || player.level().dimension() != dimension || !UniverseDimension.is(player.level())) {
				continue;
			}

			Vec3 here = player.position();
			Vec3 mapped = Seams.mapInto(player.level(), here, x, y, z);

			// Players on the same face were handled by the game itself.
			if (mapped != here && mapped.distanceToSqr(x, y, z) < range * range) {
				player.connection.send(packet);
			}
		}
	}
}
