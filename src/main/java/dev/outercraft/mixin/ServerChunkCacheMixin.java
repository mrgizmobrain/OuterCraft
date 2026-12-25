package dev.outercraft.mixin;

import java.util.function.BooleanSupplier;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.thread.BlockableEventLoop;
import net.minecraft.world.level.ChunkPos;

import dev.outercraft.galaxy.Galaxies;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;
import dev.outercraft.universe.WorldScale;

/**
 * In a very tall universe (a big world), the server keeps fewer chunks round each player than it is
 * asked to (see {@link WorldScale#viewCap}): each of its chunks holds hundreds of sub-chunks. Clients
 * draw the planet's far model past them.
 */
@Mixin(ServerChunkCache.class)
abstract class ServerChunkCacheMixin {
	@Shadow
	@Final
	private ServerLevel level;
	@Shadow
	@Final
	public ChunkMap chunkMap;

	@Shadow
	private @Nullable ChunkHolder getVisibleChunkIfPresent(long chunk) {
		throw new AssertionError();
	}

	/** Chunks loaded and finished between ticks, with the universe of their level's galaxy (Phase 7f). */
	@WrapMethod(method = "pollTask")
	private boolean outercraft$inItsGalaxy(Operation<Boolean> original) {
		Universe before = Universe.enter(Galaxies.universeOf(level));

		try {
			return original.call();
		} finally {
			Universe.leave(before);
		}
	}

	/**
	 * A chunk the server stands still for (where a player is teleported to, say) is made before all others. The game itself has only a
	 * few being made at a time; here what players see of the neighboring faces is as well, and the far ground, and the one waited for had
	 * its turn after all of those: the server stood still for up to 23 seconds (play-tests until 2026-12-24).
	 *
	 * <p>(Left out where another mod has changed how the game waits for chunks.)
	 */
	@WrapOperation(method = "getChunk(IILnet/minecraft/world/level/chunk/status/ChunkStatus;Z)Lnet/minecraft/world/level/chunk/ChunkAccess;", require = 0,
			at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerChunkCache$MainThreadExecutor;managedBlock(Ljava/util/function/BooleanSupplier;)V"))
	private void outercraft$waitedForFirst(@Coerce BlockableEventLoop<Runnable> executor, BooleanSupplier there, Operation<Void> original,
			@Local(argsOnly = true, ordinal = 0) int x, @Local(argsOnly = true, ordinal = 1) int z) {
		ChunkHolder chunk = there.getAsBoolean() ? null : getVisibleChunkIfPresent(ChunkPos.pack(x, z));

		if (chunk == null) {
			original.call(executor, there);
			return;
		}

		chunkMap.onLevelChange(chunk.getPos(), chunk::getQueueLevel, 0, chunk::setQueueLevel);

		try {
			original.call(executor, there);
		} finally {
			chunkMap.onLevelChange(chunk.getPos(), chunk::getQueueLevel, chunk.getTicketLevel(), chunk::setQueueLevel);
		}
	}

	@ModifyVariable(method = "setViewDistance", at = @At("HEAD"), argsOnly = true)
	private int outercraft$shorterViewInTallWorlds(int distance) {
		return capped(distance);
	}

	@ModifyVariable(method = "setSimulationDistance", at = @At("HEAD"), argsOnly = true)
	private int outercraft$shorterRunInTallWorlds(int distance) {
		return capped(distance);
	}

	private int capped(int distance) {
		return UniverseDimension.is(level) ? Math.min(distance, WorldScale.viewCap(level.getHeight())) : distance;
	}
}
