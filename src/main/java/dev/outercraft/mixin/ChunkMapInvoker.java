package dev.outercraft.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerPlayer;

/** Lets the Nether's layers have a player's chunks worked out again as the layers slide (see {@link dev.outercraft.nether.NetherService}). */
@Mixin(ChunkMap.class)
public interface ChunkMapInvoker {
	@Invoker("updateChunkTracking")
	void outercraft$updateChunkTracking(ServerPlayer player);
}
