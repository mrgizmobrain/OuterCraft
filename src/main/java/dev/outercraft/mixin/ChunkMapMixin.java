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
		if (!UniverseDimension.is(level)) {
			return;
		}

		ci.cancel();

		if (player.level() != level) {
			return;
		}

		ChunkPos center = player.chunkPosition();
		Universe universe = UniverseDimension.universe(level);
		int fullViewDistance = getPlayerViewDistance(player), viewDistance = fullViewDistance;

		// Space plots hold no blocks. A few chunks around the player are enough to keep them ticking,
		// and anyone moving at orbital speed crosses chunks too fast to be sent a full view of nothing.
		// (An orbiting plot they are coming up to is sent as far as they can see; see ForeignViews.)
		if (universe.spaceBodyAt(player.getBlockX(), player.getBlockZ()) != null) {
			viewDistance = Math.min(viewDistance, SPACE_VIEW_DISTANCE);
		}

		LongSet extra = ForeignViews.compute(universe, player.getX(), player.getY(), player.getZ(), fullViewDistance, dev.outercraft.universe.UniverseClock.time(level));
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

	/** When a player leaves (their view is replaced by a non-composite one), let the extra chunks unload. */
	@Inject(method = "applyChunkTrackingView", at = @At("HEAD"))
	private void outercraft$releaseOnReplace(ServerPlayer player, ChunkTrackingView next, CallbackInfo ci) {
		if (player.level() == level && !(next instanceof CompositeTrackingView)) {
			outercraft$updateTickets(player.getChunkTrackingView(), LongSet.of());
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
