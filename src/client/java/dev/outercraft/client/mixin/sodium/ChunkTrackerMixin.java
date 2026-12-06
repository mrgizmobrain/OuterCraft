package dev.outercraft.client.mixin.sodium;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.caffeinemc.mods.sodium.client.render.chunk.map.ChunkTracker;
import net.minecraft.world.level.ChunkPos;

import dev.outercraft.client.compat.sodium.FoldedSodium;

/**
 * Sodium builds a chunk once it and all eight round it have their blocks and light. Of a neighboring
 * face only what can be seen is sent, so the chunks at the rim of that would never be built (holes in
 * the face, the far ground showing through). With folded faces a chunk is built once it has its own
 * blocks and light; those round it arriving later have it built again (the game marks it changed as
 * their light is turned on), as the game's own renderer does.
 */
@Mixin(ChunkTracker.class)
abstract class ChunkTrackerMixin {
	@Shadow
	@Final
	private Long2IntOpenHashMap chunkStatus;

	@Shadow
	@Final
	private LongOpenHashSet chunkReady;

	@Shadow
	@Final
	private LongSet unloadQueue;

	@Shadow
	@Final
	private LongSet loadQueue;

	@Inject(method = "updateMerged", at = @At("HEAD"), cancellable = true)
	private void outercraft$readyOnItsOwn(int x, int z, CallbackInfo ci) {
		if (!FoldedSodium.ACTIVE) {
			return;
		}

		ci.cancel();
		long key = ChunkPos.pack(x, z);

		if (chunkStatus.get(key) == 3) {
			if (chunkReady.add(key) && !unloadQueue.remove(key)) {
				loadQueue.add(key);
			}
		} else if (chunkReady.remove(key) && !loadQueue.remove(key)) {
			unloadQueue.add(key);
		}
	}
}
