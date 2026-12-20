package dev.outercraft.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.dimension.end.EnderDragonFight;
import net.minecraft.world.level.levelgen.feature.EndSpikeFeature;

import dev.outercraft.galaxy.GalaxyFights;

/**
 * The game's dragon fight, made for one dragon at the End's middle, kept to its own middle for other galaxies' fights
 * on their islands in home's End (see GalaxyFights): it keeps its own chunks loaded, finds only its own dragon (not
 * another island's), counts the crystals on its own spikes, and opens no End gateways. Home's, at the middle, is as it was.
 */
@Mixin(EnderDragonFight.class)
abstract class EnderDragonFightMixin {
	@Shadow
	private BlockPos origin;

	@ModifyArg(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;addTicketWithRadius(Lnet/minecraft/server/level/TicketType;Lnet/minecraft/world/level/ChunkPos;I)V"), index = 1)
	private ChunkPos outercraft$keepOwnChunks(ChunkPos pos) {
		return ChunkPos.containing(origin);
	}

	@ModifyArg(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache;removeTicketWithRadius(Lnet/minecraft/server/level/TicketType;Lnet/minecraft/world/level/ChunkPos;I)V"), index = 1)
	private ChunkPos outercraft$letGoOwnChunks(ChunkPos pos) {
		return ChunkPos.containing(origin);
	}

	@WrapOperation(method = {"findOrCreateDragon", "scanState"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;getDragons()Ljava/util/List;"))
	private List<? extends EnderDragon> outercraft$ownDragon(ServerLevel level, Operation<List<? extends EnderDragon>> original) {
		BlockPos own = origin;
		return original.call(level).stream().filter(dragon -> dragon.getFightOrigin().equals(own)).toList();
	}

	@WrapOperation(method = {"updateCrystalCount", "resetSpikeCrystals"}, at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/levelgen/feature/EndSpikeFeature;getSpikesForLevel(Lnet/minecraft/world/level/WorldGenLevel;)Ljava/util/List;"))
	private List<EndSpikeFeature.EndSpike> outercraft$ownSpikes(WorldGenLevel level, Operation<List<EndSpikeFeature.EndSpike>> original) {
		return GalaxyFights.moved(original.call(level), origin);
	}

	@Inject(method = "spawnNewGateway()V", at = @At("HEAD"), cancellable = true)
	private void outercraft$noGatewaysElsewhere(CallbackInfo ci) {
		if (origin.getX() != 0 || origin.getZ() != 0) {
			ci.cancel();
		}
	}
}
