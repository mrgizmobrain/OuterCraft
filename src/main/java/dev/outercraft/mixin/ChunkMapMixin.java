package dev.outercraft.mixin;

import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongSet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;

import dev.outercraft.OuterCraft;
import dev.outercraft.tracking.CompositeTrackingView;
import dev.outercraft.tracking.ForeignViews;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseDimension;

/**
 * In the universe dimension, widens each player's set of tracked chunks to include nearby chunks of
 * neighboring planet faces (see {@link ForeignViews}), and keeps those chunks loaded.
 */
@Mixin(ChunkMap.class)
abstract class ChunkMapMixin {
	/** Chunk view distance for players in a (block-free) space plot. */
	@org.spongepowered.asm.mixin.Unique
	private static final int SPACE_VIEW_DISTANCE = 4;

	@Shadow
	@Final
	private ServerLevel level;

	@Shadow
	private int getPlayerViewDistance(ServerPlayer player) {
		throw new AssertionError();
	}

	@Shadow
	private void markChunkPendingToSend(ServerPlayer player, ChunkPos pos) {
		throw new AssertionError();
	}

	@Shadow
	private static void dropChunk(ServerPlayer player, ChunkPos pos) {
		throw new AssertionError();
	}

	@Inject(method = "updateChunkTracking", at = @At("HEAD"), cancellable = true)
	private void outercraft$trackNeighboringFaces(ServerPlayer player, CallbackInfo ci) {
		boolean nether = dev.outercraft.nether.NetherLayers.is(level);

		if (!UniverseDimension.is(level) && !nether) {
			return;
		}

		ci.cancel();

		if (player.level() != level) {
			return;
		}

		ChunkPos center = player.chunkPosition();
		int fullViewDistance = getPlayerViewDistance(player), viewDistance = fullViewDistance;
		LongSet extra;

		if (nether) {
			// The Nether's other two layers round where the player is in each (Phase 7d).
			extra = dev.outercraft.nether.NetherService.otherLayersChunks(player, fullViewDistance);
		} else {
			extra = outercraft$foreignChunks(player, fullViewDistance);
			viewDistance = outercraft$viewDistanceThere(player, fullViewDistance);
		}

		outercraft$track(player, center, viewDistance, extra);
	}

	/** In the universe dimension: a player in empty space is sent few chunks or none (see below). */
	@org.spongepowered.asm.mixin.Unique
	private int outercraft$viewDistanceThere(ServerPlayer player, int fullViewDistance) {
		Universe universe = UniverseDimension.universe(level);
		int viewDistance = fullViewDistance;

		// Space plots hold no blocks. A few chunks around the player are enough to keep them ticking,
		// and anyone moving at orbital speed crosses chunks too fast to be sent a full view of nothing;
		// going fast, nothing at all. (An orbiting plot or ground they are coming up to is sent as far as
		// they can see, and ahead along their path; see ForeignViews.)
		if (outercraft$inEmptySpace(universe, player)) {
			viewDistance = Math.min(viewDistance, outercraft$fastInSpace(player) ? 0 : SPACE_VIEW_DISTANCE);
		}

		return viewDistance;
	}

	/** In the universe dimension: neighboring faces' chunks and what lies ahead (see ForeignViews). */
	@org.spongepowered.asm.mixin.Unique
	private LongSet outercraft$foreignChunks(ServerPlayer player, int fullViewDistance) {
		Universe universe = UniverseDimension.universe(level);
		double t = dev.outercraft.universe.UniverseClock.time(level);
		LongSet extra = ForeignViews.compute(universe, player.getX(), player.getY(), player.getZ(), fullViewDistance, t);
		outercraft$keepAhead(player, universe, extra, t);
		return extra;
	}

	@org.spongepowered.asm.mixin.Unique
	private void outercraft$track(ServerPlayer player, ChunkPos center, int viewDistance, LongSet extra) {
		CompositeTrackingView next = new CompositeTrackingView((ChunkTrackingView.Positioned) ChunkTrackingView.of(center, viewDistance), extra);
		ChunkTrackingView previous = player.getChunkTrackingView();

		if (next.equals(previous)) {
			return;
		}

		ChunkPos previousCenter = previous instanceof CompositeTrackingView c ? c.primary().center()
				: previous instanceof ChunkTrackingView.Positioned p ? p.center() : null;

		if (!center.equals(previousCenter)) {
			player.connection.send(new ClientboundSetChunkCacheCenterPacket(center.x(), center.z()));
		}

		// A proper set difference: a chunk that stays visible (even if it moves between the normal
		// circle and the extra set) is neither dropped nor sent again.
		LongSet before = CompositeTrackingView.chunksOf(previous);
		LongSet after = CompositeTrackingView.chunksOf(next);

		for (LongIterator it = before.iterator(); it.hasNext();) {
			long packed = it.nextLong();

			if (!after.contains(packed)) {
				dropChunk(player, ChunkPos.unpack(packed));
			}
		}

		for (LongIterator it = after.iterator(); it.hasNext();) {
			long packed = it.nextLong();

			if (!before.contains(packed)) {
				markChunkPendingToSend(player, ChunkPos.unpack(packed));
			}
		}

		outercraft$updateTickets(previous, extra);
		player.setChunkTrackingView(next);
	}

	/** Faster than this through a space plot, in blocks a tick, a player has no chunks of empty space loaded round them. */
	@org.spongepowered.asm.mixin.Unique
	private static final double FAST_IN_SPACE = 8;

	/**
	 * The game loads and keeps (and so saves) every chunk within a player's view and simulation distance.
	 * Out in space there is nothing in them, and someone going fast would have dozens of new ones made
	 * every tick; so a fast player in a space plot is treated as the game treats a spectator who does
	 * not generate chunks. (Players are ticked whether or not their chunk is loaded.)
	 */
	@com.llamalad7.mixinextras.injector.ModifyReturnValue(method = "skipPlayer", at = @At("RETURN"))
	private boolean outercraft$noChunksWhenFastInSpace(boolean skip, ServerPlayer player) {
		return skip || outercraft$fastInSpace(player);
	}

	/**
	 * Whether a player has no chunks loaded round them: going fast through a space, or anywhere out between the stars past
	 * every star's sphere (Phase 7c), where there is never anything, and flights go from a crawl to hundreds of blocks a
	 * tick. In a star's sphere, its space (Phase 7c.3), as in any space.
	 */
	@org.spongepowered.asm.mixin.Unique
	private boolean outercraft$fastInSpace(ServerPlayer player) {
		if (!UniverseDimension.is(level)) {
			return false;
		}

		Universe universe = UniverseDimension.universe(level);

		if (dev.outercraft.universe.Interstellar.isIn(player.getX(), player.getY(), player.getZ())
				&& dev.outercraft.universe.Interstellar.of(universe).within(player.getX(), player.getY(), player.getZ()) < 0) {
			return true;
		}

		return player.getKnownMovement().lengthSqr() > FAST_IN_SPACE * FAST_IN_SPACE && outercraft$inEmptySpace(universe, player);
	}

	/** Whether a player is somewhere with no blocks at all: a space plot, or out between the stars (Phase 7c). */
	@org.spongepowered.asm.mixin.Unique
	private static boolean outercraft$inEmptySpace(Universe universe, ServerPlayer player) {
		return universe.spaceBodyAt(player.getBlockX(), player.getBlockY(), player.getBlockZ()) != null || dev.outercraft.universe.Interstellar.isIn(player.getX(), player.getY(), player.getZ());
	}

	/** Chunks sent ahead of each fast player along their path, and until when (game time) they are kept. */
	@org.spongepowered.asm.mixin.Unique
	private final java.util.Map<java.util.UUID, it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap> outercraft$ahead = new java.util.HashMap<>();

	/**
	 * How long, in ticks, chunks sent ahead of a player stay sent after they were last foreseen. Crossing
	 * into a face's map, the server's idea of how the player moves is for a moment still in the old
	 * map's axes, or the jump between the maps; the ground ahead must not be dropped and sent again then.
	 */
	@org.spongepowered.asm.mixin.Unique
	private static final long KEEP_AHEAD = 100;

	/** Adds to {@code extra} what lies ahead on the player's path (see ForeignViews), kept a while once foreseen. */
	@org.spongepowered.asm.mixin.Unique
	private void outercraft$keepAhead(ServerPlayer player, Universe universe, LongSet extra, double t) {
		net.minecraft.world.phys.Vec3 moving = player.getKnownMovement();
		it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap kept = outercraft$ahead.computeIfAbsent(player.getUUID(), k -> new it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap());
		long now = level.getGameTime();

		// Anything this fast is a jump between maps, not movement.
		if (moving.lengthSqr() < 1000 * 1000) {
			LongSet ahead = ForeignViews.compute(universe, player.getX(), player.getY(), player.getZ(), moving.x, moving.y, moving.z, getPlayerViewDistance(player), t);
			ahead.removeAll(extra);

			for (it.unimi.dsi.fastutil.longs.LongIterator it = ahead.iterator(); it.hasNext();) {
				kept.put(it.nextLong(), now + KEEP_AHEAD);
			}
		}

		kept.long2LongEntrySet().removeIf(entry -> entry.getLongValue() < now);
		extra.addAll(kept.keySet());
	}

	/** When a player leaves (their view is replaced by a non-composite one), let the extra chunks unload. */
	@Inject(method = "applyChunkTrackingView", at = @At("HEAD"))
	private void outercraft$releaseOnReplace(ServerPlayer player, ChunkTrackingView next, CallbackInfo ci) {
		if (player.level() == level && !(next instanceof CompositeTrackingView)) {
			outercraft$updateTickets(player.getChunkTrackingView(), LongSet.of());
			outercraft$ahead.remove(player.getUUID());
		}
	}

	@org.spongepowered.asm.mixin.Unique
	/** Holds a loading ticket on every extra chunk so the server generates and keeps it. */
	private void outercraft$updateTickets(ChunkTrackingView previous, LongSet extra) {
		LongSet old = previous instanceof CompositeTrackingView c ? c.extra() : LongSet.of();

		for (LongIterator it = old.iterator(); it.hasNext();) {
			long packed = it.nextLong();

			if (!extra.contains(packed)) {
				level.getChunkSource().removeTicketWithRadius(OuterCraft.FOREIGN_VIEW_TICKET, ChunkPos.unpack(packed), 2);
			}
		}

		for (LongIterator it = extra.iterator(); it.hasNext();) {
			long packed = it.nextLong();

			if (!old.contains(packed)) {
				level.getChunkSource().addTicketWithRadius(OuterCraft.FOREIGN_VIEW_TICKET, ChunkPos.unpack(packed), 2);
			}
		}
	}
}
