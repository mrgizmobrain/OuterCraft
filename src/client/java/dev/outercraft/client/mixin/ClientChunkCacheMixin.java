package dev.outercraft.client.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMaps;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import net.minecraft.client.multiplayer.ClientChunkCache;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;

import dev.outercraft.client.compat.sodium.FoldedSodium;
import dev.outercraft.client.render.FarChunks;
import dev.outercraft.client.render.seam.FoldedFaces;
import dev.outercraft.client.render.seam.SeamMeshing;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.universe.UniverseDimension;

/**
 * Vanilla's client only has room for chunks in a square around the player and throws away anything
 * else the server sends. In the universe dimension the server also sends chunks of neighboring
 * planet faces, which live in far-away plots; this keeps those in a side map so the rest of the
 * client (block updates, lighting, entities, our renderer) can find them like any other chunk.
 */
@Mixin(ClientChunkCache.class)
abstract class ClientChunkCacheMixin implements FarChunks {
	@Override
	public long[] outercraft$farChunkKeys() {
		synchronized (outercraft$farChunks) {
			return outercraft$farChunks.keySet().toLongArray();
		}
	}

	@Shadow
	@Final
	private ClientLevel level;

	/** Read from render worker threads as well as the main thread, hence synchronized. */
	@Unique
	private final Long2ObjectMap<LevelChunk> outercraft$farChunks = Long2ObjectMaps.synchronize(new Long2ObjectOpenHashMap<>());

	/** Reached only when vanilla is about to ignore a chunk for being out of range. */
	@Inject(
			method = "replaceWithPacketData",
			at = @At(value = "INVOKE", target = "Lorg/slf4j/Logger;warn(Ljava/lang/String;Ljava/lang/Object;Ljava/lang/Object;)V", remap = false),
			cancellable = true)
	private void outercraft$keepFarChunk(int chunkX, int chunkZ, ClientboundLevelChunkPacketData chunkData, CallbackInfoReturnable<LevelChunk> cir) {
		if (!UniverseDimension.is(level) && !NetherLayers.is(level)) {
			return;
		}

		long key = ChunkPos.pack(chunkX, chunkZ);
		LevelChunk chunk = outercraft$farChunks.get(key);
		ChunkPos pos = new ChunkPos(chunkX, chunkZ);

		if (chunk == null) {
			chunk = new LevelChunk(level, pos);
			outercraft$farChunks.put(key, chunk);
		}

		chunk.replaceWithPacketData(chunkX, chunkZ, chunkData);
		level.onChunkLoaded(pos);
		outercraft$revealIn(chunk);
		FoldedFaces.onChunkLoaded(pos);

		if (FoldedFaces.SODIUM) {
			// Sodium hears of a chunk where the game stores it, which a kept one skips; its own face's manager builds it.
			FoldedSodium.onKeptChunk(level, chunkX, chunkZ);
		}

		cir.setReturnValue(chunk);
	}

	/**
	 * A neighboring face's chunk has arrived: sections of the player's own map that its blocks are
	 * built into may have been noted as empty (and so skipped) until now.
	 */
	@Unique
	private void outercraft$revealIn(LevelChunk farChunk) {
		if (FoldedFaces.FOLDED) {
			// Folded faces: a section builds only its own blocks, so a neighboring face's make none of it non-empty.
			return;
		}

		ClientChunkCache.Storage s = storage;
		ChunkPos pos = farChunk.getPos();

		for (int i = 0; i < farChunk.getSections().length; i++) {
			if (farChunk.getSections()[i].hasOnlyAir()) {
				continue;
			}

			for (long node : SeamMeshing.viewsOf(pos.x(), farChunk.getSectionYFromSectionIndex(i), pos.z())) {
				int x = SectionPos.x(node), z = SectionPos.z(node);

				if (s.inRange(x, z) && s.getChunk(s.getIndex(x, z)) != null) {
					s.markSectionNotEmpty(node);
				}
			}
		}
	}

	/**
	 * A section has just had its first block put in (or its last taken out). Sections of other faces'
	 * maps that it is built into, noted as empty while it was, are not any more: otherwise the
	 * renderer would go on skipping them, and a block put just past an edge would not be seen from
	 * the other face. (Emptied again, they are left to be noted afresh when next refreshed.)
	 */
	@Inject(method = "onSectionEmptinessChanged", at = @At("HEAD"))
	private void outercraft$revealWhereSeen(int sectionX, int sectionY, int sectionZ, boolean empty, CallbackInfo ci) {
		if (empty || !UniverseDimension.is(level) || FoldedFaces.FOLDED) {
			return;
		}

		ClientChunkCache.Storage s = storage;

		for (long node : SeamMeshing.viewsOf(sectionX, sectionY, sectionZ)) {
			int x = SectionPos.x(node), z = SectionPos.z(node);

			if (s.inRange(x, z) && s.getChunk(s.getIndex(x, z)) != null) {
				s.markSectionNotEmpty(node);
			}
		}
	}

	/** A chunk that vanilla has now stored normally no longer needs its side-map copy. */
	@Inject(method = "replaceWithPacketData", at = @At("RETURN"))
	private void outercraft$forgetSuperseded(int chunkX, int chunkZ, ClientboundLevelChunkPacketData chunkData, CallbackInfoReturnable<LevelChunk> cir) {
		long key = ChunkPos.pack(chunkX, chunkZ);
		LevelChunk far = outercraft$farChunks.get(key);

		if (far != null && cir.getReturnValue() != null && cir.getReturnValue() != far) {
			outercraft$farChunks.remove(key);
		}
	}

	// (Where the game finds none, rather than before it looks: a cancellable hook made an object at every
	// one of these lookups, a great many; found on 2026-12-02. A chunk kept aside is never in its own square.)
	@ModifyReturnValue(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/LevelChunk;", at = @At("RETURN"))
	private LevelChunk outercraft$findFarChunk(LevelChunk found, @Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int z) {
		if ((found == null || found instanceof EmptyLevelChunk) && !outercraft$farChunks.isEmpty()) {
			LevelChunk far = outercraft$farChunks.get(ChunkPos.pack(x, z));

			if (far != null) {
				return far;
			}
		}

		return found;
	}

	@Shadow
	private volatile ClientChunkCache.Storage storage;

	@Shadow
	private static int calculateStorageRange(int viewRange) {
		throw new AssertionError();
	}

	/**
	 * The view center is about to jump (the player changed face). Vanilla would silently lose every
	 * chunk that falls outside the new square; move those to the side map instead, since the server
	 * still considers them sent.
	 */
	@Inject(method = "updateViewCenter", at = @At("HEAD"))
	private void outercraft$keepChunksLeavingTheSquare(int x, int z, CallbackInfo ci) {
		outercraft$keepOutside(x, z, storage.chunkRadius);
	}

	/**
	 * Likewise when the square is about to shrink with the render distance. (Until 2026-12-25 those outside were lost, though of what
	 * was seen just before crossing an edge the server drops nothing for a while: farther again within that while, it sent none of them,
	 * and the ground there stayed far ground until the world was joined anew.)
	 */
	@Inject(method = "updateViewRadius", at = @At("HEAD"))
	private void outercraft$keepChunksOfALongerView(int viewRange, CallbackInfo ci) {
		outercraft$keepOutside(storage.viewCenterX, storage.viewCenterZ, calculateStorageRange(viewRange));
	}

	/** Moves the chunks outside a square to the side map. */
	@Unique
	private void outercraft$keepOutside(int x, int z, int radius) {
		if (!UniverseDimension.is(level) && !NetherLayers.is(level)) {
			return;
		}

		ClientChunkCache.Storage s = storage;

		for (int i = 0; i < s.chunks.length(); i++) {
			LevelChunk chunk = s.chunks.get(i);

			if (chunk != null && (Math.abs(chunk.getPos().x() - x) > radius || Math.abs(chunk.getPos().z() - z) > radius)) {
				s.chunks.set(i, null);
				s.chunkCount--;

				// (The game's renderer is told of each of its sections; Sodium has its own list of the chunks there are. For a
				// thousand chunks that was most of a crossing.)
				if (!FoldedFaces.SODIUM) {
					s.onChunkRemoved(chunk);
				}

				outercraft$farChunks.put(chunk.getPos().pack(), chunk);
				FoldedFaces.onChunkLoaded(chunk.getPos());
			}
		}
	}

	/** ...and chunks that were in the side map but are inside the new square go back to vanilla's store. */
	@Inject(method = "updateViewCenter", at = @At("TAIL"))
	private void outercraft$adoptChunksEnteringTheSquare(int x, int z, CallbackInfo ci) {
		outercraft$adoptInside();
	}

	@Inject(method = "updateViewRadius", at = @At("TAIL"))
	private void outercraft$adoptChunksOfALongerView(int viewRange, CallbackInfo ci) {
		outercraft$adoptInside();
	}

	@Unique
	private void outercraft$adoptInside() {
		if (outercraft$farChunks.isEmpty()) {
			return;
		}

		ClientChunkCache.Storage s = storage;

		for (long key : outercraft$farChunkKeys()) {
			ChunkPos pos = ChunkPos.unpack(key);

			if (s.inRange(pos.x(), pos.z())) {
				LevelChunk chunk = outercraft$farChunks.remove(key);

				if (chunk != null) {
					int index = s.getIndex(pos.x(), pos.z());

					if (FoldedFaces.SODIUM && s.chunks.compareAndSet(index, null, chunk)) {
						s.chunkCount++;
					} else {
						s.replace(index, chunk);
					}

					FoldedFaces.onChunkToGame(pos);
				}
			}
		}
	}

	@Inject(method = "drop", at = @At("HEAD"))
	private void outercraft$dropFarChunk(ChunkPos pos, CallbackInfo ci) {
		FoldedFaces.onChunkUnloaded(pos);
		LevelChunk far = outercraft$farChunks.remove(pos.pack());

		if (far != null) {
			level.unload(far);
			// Its blocks may be built into other faces' terrain; those sections must be rebuilt without them.
			level.setSectionRangeDirty(pos.x(), level.getMinSectionY(), pos.z(), pos.x(), level.getMaxSectionY(), pos.z());
		}
	}
}
