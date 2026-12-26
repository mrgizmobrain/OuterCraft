package dev.outercraft.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket.PositionedAdvancement;
import net.minecraft.server.PlayerAdvancements;
import net.minecraft.server.level.ServerPlayer;

import dev.outercraft.advancement.GamesAdvancements;

/** Tells players in an OuterCraft world the way to the Nether there is there (see {@link GamesAdvancements}). */
@Mixin(PlayerAdvancements.class)
abstract class PlayerAdvancementsMixin {
	@Shadow
	private ServerPlayer player;

	@ModifyArg(method = "flushDirty", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/network/protocol/game/ClientboundUpdateAdvancementsPacket;<init>(ZLjava/util/List;Ljava/util/Set;Ljava/util/Map;Z)V"))
	private List<PositionedAdvancement> outercraft$asTheyAreHere(List<PositionedAdvancement> added) {
		return GamesAdvancements.asTold(player.level().getServer(), added);
	}
}
