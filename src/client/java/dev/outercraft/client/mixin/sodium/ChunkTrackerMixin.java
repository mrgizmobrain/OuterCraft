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
 * Sodium builds a chunk once it and all eight round it have their blocks and light. Of an orbiting plot only
 * what is near is sent, with nothing round it, so its chunks at the rim of that would never be built: there a
 * chunk is built once it has its own blocks and light, and again as those round it come.
 *
 * <p>(Until 2026-12-23 the faces' chunks were too, for want of those past the rim of what can be seen of a
 * neighboring face; now those are sent with it, see ForeignViews. Built again for each neighbor that came, every
 * section was built up to nine times over just after crossing an edge.)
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
		if (!FoldedSodium.ACTIVE || FoldedSodium.comesWithNeighbors(x, z)) {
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
