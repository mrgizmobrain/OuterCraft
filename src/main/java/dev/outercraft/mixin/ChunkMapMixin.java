package dev.outercraft.mixin;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongPredicate;
import java.util.function.LongToDoubleFunction;
import java.util.function.Supplier;

import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

import dev.outercraft.handoff.Handoff;
import dev.outercraft.nether.NetherLayers;
import dev.outercraft.nether.NetherService;
import dev.outercraft.players.RoundPlayers;
import dev.outercraft.tracking.BlockColumns;
import dev.outercraft.tracking.CompositeTrackingView;
import dev.outercraft.tracking.ForeignViews;
import dev.outercraft.tracking.TicketsOf;
import dev.outercraft.tracking.ViewTickets;
import dev.outercraft.universe.BodySpec;
import dev.outercraft.universe.Interstellar;
import dev.outercraft.universe.Universe;
import dev.outercraft.universe.UniverseClock;
import dev.outercraft.universe.UniverseDimension;

/**
 * In the universe dimension, widens each player's set of tracked chunks to include nearby chunks of
 * neighboring planet faces (see {@link ForeignViews}), and keeps those chunks loaded.
 */
@Mixin(ChunkMap.class)
abstract class ChunkMapMixin {
	/** Chunk view distance for players in a (block-free) space plot. */
	@Unique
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
		boolean nether = NetherLayers.is(level);

		if (!UniverseDimension.is(level) && !nether) {
			return;
		}

		ci.cancel();

		if (player.level() != level) {
			return;
		}

		int fullViewDistance = getPlayerViewDistance(player);

		if (nether) {
			// The Nether's other two layers round where the player is in each (Phase 7d).
			outercraft$track(player, new ChunkTrackingView.Positioned(player.chunkPosition(), fullViewDistance), NetherService.otherLayersChunks(player, fullViewDistance), null,
					() -> NetherService.otherLayersDistance(player));
			return;
		}

		Universe universe = UniverseDimension.universe(level);
		double t = UniverseClock.time(level);
		ChunkTrackingView.Positioned circle = new ChunkTrackingView.Positioned(player.chunkPosition(), outercraft$viewDistanceThere(universe, player, fullViewDistance));
		outercraft$track(player, circle, outercraft$foreignChunks(player, universe, circle, fullViewDistance, t), universe,
				() -> ForeignViews.distanceFrom(universe, player.getX(), player.getY(), player.getZ(), t));
	}

	/** In the universe dimension: a player in empty space is sent few chunks or none (see below). */
	@Unique
	private int outercraft$viewDistanceThere(Universe universe, ServerPlayer player, int fullViewDistance) {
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

	/**
	 * What was last worked out for a player (see below): where they were, how far they see, which chunks had been found to
	 * hold blocks, the chunks in sight, and those with what is kept.
	 */
	@Unique
	private record outercraft$Seen(Vec3 at, int view, int simulated, int built, LongSet chunks, LongSet withKept) {
	}

	@Unique
	private final Map<UUID, outercraft$Seen> outercraft$seen = new HashMap<>();

	/** On a face, the chunks of the others are worked out again once the player has moved this far (blocks): it takes the best part of a millisecond with a long view. */
	@Unique
	private static final double SEEN_AFRESH = 1.5;

	/**
	 * In the universe dimension: neighboring faces' chunks and what lies ahead (see ForeignViews), and those kept a while
	 * once sent. The same set again as long as nothing has changed.
	 */
	@Unique
	private LongSet outercraft$foreignChunks(ServerPlayer player, Universe universe, ChunkTrackingView.Positioned circle, int view, double t) {
		Vec3 at = player.position(), moving = player.getKnownMovement();
		BodySpec body = universe.bodyAt(player.getBlockX(), player.getBlockZ());
		Long2LongOpenHashMap kept = outercraft$kept.computeIfAbsent(player.getUUID(), k -> new Long2LongOpenHashMap());
		outercraft$Seen last = outercraft$seen.get(player.getUUID());
		LongPredicate built = BlockColumns.built(level);
		int version = BlockColumns.version();
		// (Fast, what lies ahead changes though the player has not come that far yet: in space, and coming down through a ceiling.)
		boolean ahead = moving.lengthSqr() < 1000 * 1000 && (body == null || moving.lengthSqr() > Handoff.SWEEP_FROM * Handoff.SWEEP_FROM);
		// (In a body's space the ground turns under them, however still they are. Another map is always far off.)
		// (With planets drawn as balls the ground goes on over an edge as it does anywhere, and is seen as far.)
		int simulated = RoundPlayers.wants(player) ? Integer.MAX_VALUE : 16 * level.getServer().getPlayerList().getSimulationDistance();
		boolean same = body != null && !ahead && last != null && last.view == view && last.simulated == simulated && last.built == version
				&& last.at.distanceToSqr(at) < SEEN_AFRESH * SEEN_AFRESH;
		LongSet chunks = same ? last.chunks : ForeignViews.compute(universe, at.x, at.y, at.z, 0, 0, 0, view, simulated, t, built);
		long now = level.getGameTime();

		if (ahead) {
			for (LongIterator it = ForeignViews.compute(universe, at.x, at.y, at.z, moving.x, moving.y, moving.z, view, simulated, t, built).iterator(); it.hasNext();) {
				long chunk = it.nextLong();

				if (!chunks.contains(chunk)) {
					kept.merge(chunk, now + KEEP_AHEAD, Math::max);
				}
			}
		}

		if (!same) {
			outercraft$keepBehind(player, universe, circle, body, chunks, kept, now);
		}

		boolean letGo = kept.long2LongEntrySet().removeIf(entry -> entry.getLongValue() < now);

		if (same && !letGo) {
			return last.withKept;
		}

		LongSet withKept = chunks;

		if (!kept.isEmpty()) {
			withKept = new LongOpenHashSet(chunks);
			withKept.addAll(kept.keySet());
		}

		outercraft$seen.put(player.getUUID(), new outercraft$Seen(same ? last.at : at, view, simulated, version, chunks, withKept));
		return withKept;
	}

	/**
	 * Just gone over to another map of the body they were on (over an edge, or up into its space): what they were sent and no
	 * longer see is kept a while all the same. Someone at an edge goes back and forth over it, and letting go of the thousand
	 * chunks behind them, to make and send them again a few seconds later, held up the server and the client both ways.
	 *
	 * <p>What was only being kept already goes when it was to. (Until 2026-12-25 it was kept on at every edge crossed: flying round a
	 * planet, all of it was held.)
	 */
	@Unique
	private void outercraft$keepBehind(ServerPlayer player, Universe universe, ChunkTrackingView.Positioned circle, BodySpec body, LongSet chunks, Long2LongOpenHashMap kept, long now) {
		if (!(player.getChunkTrackingView() instanceof CompositeTrackingView before)) {
			return;
		}

		ChunkPos from = before.primary().center(), to = circle.center();
		outercraft$Seen last = outercraft$seen.get(player.getUUID());

		if (Math.max(Math.abs(from.x() - to.x()), Math.abs(from.z() - to.z())) <= CompositeTrackingView.SAME_MAP) {
			return;
		}

		BodySpec around = body != null ? body : universe.spaceBodyAt(player.getX(), player.getY(), player.getZ());
		int i = 0;

		for (LongIterator it = before.all().iterator(); it.hasNext();) {
			long chunk = it.nextLong();
			int x = ChunkPos.getX(chunk), z = ChunkPos.getZ(chunk);

			if (around != null && !chunks.contains(chunk) && universe.bodyAt(x * 16 + 8, z * 16 + 8) == around
					&& (!kept.containsKey(chunk) || last != null && last.chunks.contains(chunk) || before.primary().contains(x, z, true))) {
				// (Let go of a few at a time, not all in one tick.)
				kept.merge(chunk, now + KEEP_BEHIND + i++ / LET_GO_PER_TICK, Math::max);
			}
		}
	}

	@Unique
	private final ViewTickets outercraft$tickets = new ViewTickets();

	/**
	 * Has a player sent this circle of chunks and these others, and the others kept loaded.
	 *
	 * @param universe where the circle's chunks not worth having are left out by, null to leave none out
	 * @param distance how far, in blocks, a chunk is from the player: asked for only when anything has changed
	 */
	@Unique
	private void outercraft$track(ServerPlayer player, ChunkTrackingView.Positioned circle, LongSet extra, @Nullable Universe universe, Supplier<LongToDoubleFunction> distance) {
		ChunkTrackingView previous = player.getChunkTrackingView();

		if (previous instanceof CompositeTrackingView before && before.is(circle, extra)) {
			outercraft$tickets.tick(level, player.getUUID(), before.all());
			return;
		}

		CompositeTrackingView next = new CompositeTrackingView(circle, extra, universe, BlockColumns.built(level));
		ChunkPos center = circle.center(), previousCenter = previous instanceof CompositeTrackingView c ? c.primary().center()
				: previous instanceof ChunkTrackingView.Positioned p ? p.center() : null;

		if (!center.equals(previousCenter)) {
			player.connection.send(new ClientboundSetChunkCacheCenterPacket(center.x(), center.z()));
		}

		// A proper set difference: a chunk that stays visible (even if it moves between the normal
		// circle and the extra set) is neither dropped nor sent again.
		LongSet before = CompositeTrackingView.chunksOf(previous);
		LongSet after = next.all();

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

		// The others are kept loaded. So is what was held for the player and has come into their own circle, till it is out of
		// sight: the game takes a while to hold a circle that has jumped to another map (four chunks at a time, nearest
		// first), and until 2026-12-23 most of the chunks a player came over an edge to were unloaded, saved and loaded again.
		// And what the game does not itself hold of the circle, for being past the face's edge (see PlayerTicketTrackerMixin).
		LongOpenHashSet load = new LongOpenHashSet(extra);
		LongPredicate held = outercraft$tickets.heldFor(player.getUUID());

		for (LongIterator it = after.iterator(); it.hasNext();) {
			long packed = it.nextLong();

			if (held.test(packed) || universe != null && !BlockColumns.always(universe, ChunkPos.getX(packed), ChunkPos.getZ(packed), center.getChessboardDistance(ChunkPos.getX(packed), ChunkPos.getZ(packed)))) {
				load.add(packed);
			}
		}

		LongToDoubleFunction off = distance.get();
		outercraft$tickets.hold(level, player.getUUID(), load, ForeignViews.within(extra, off, 16 * level.getServer().getPlayerList().getSimulationDistance()), off);
		outercraft$tickets.tick(level, player.getUUID(), after);
		player.setChunkTrackingView(next);
	}

	/** Faster than this through a space plot, in blocks a tick, a player has no chunks of empty space loaded round them. */
	@Unique
	private static final double FAST_IN_SPACE = 8;

	/**
	 * The game loads and keeps (and so saves) every chunk within a player's view and simulation distance.
	 * Out in space there is nothing in them, and someone going fast would have dozens of new ones made
	 * every tick; so a fast player in a space plot is treated as the game treats a spectator who does
	 * not generate chunks. (Players are ticked whether or not their chunk is loaded.)
	 */
	@ModifyReturnValue(method = "skipPlayer", at = @At("RETURN"))
	private boolean outercraft$noChunksWhenFastInSpace(boolean skip, ServerPlayer player) {
		return skip || outercraft$fastInSpace(player);
	}

	/**
	 * Whether a player has no chunks loaded round them: going fast through a space, or anywhere out between the stars past
	 * every star's sphere (Phase 7c), where there is never anything, and flights go from a crawl to hundreds of blocks a
	 * tick. In a star's sphere, its space (Phase 7c.3), as in any space.
	 */
	@Unique
	private boolean outercraft$fastInSpace(ServerPlayer player) {
		if (!UniverseDimension.is(level)) {
			return false;
		}

		Universe universe = UniverseDimension.universe(level);

		if (Interstellar.isIn(player.getX(), player.getY(), player.getZ())
				&& Interstellar.of(universe).within(player.getX(), player.getY(), player.getZ()) < 0) {
			return true;
		}

		return player.getKnownMovement().lengthSqr() > FAST_IN_SPACE * FAST_IN_SPACE && outercraft$inEmptySpace(universe, player);
	}

	/** Whether a player is somewhere with no blocks at all: a space plot, or out between the stars (Phase 7c). */
	@Unique
	private static boolean outercraft$inEmptySpace(Universe universe, ServerPlayer player) {
		return universe.spaceBodyAt(player.getBlockX(), player.getBlockY(), player.getBlockZ()) != null || Interstellar.isIn(player.getX(), player.getY(), player.getZ());
	}

	/** Chunks still sent to each player though out of sight, and until when (game time): ahead of them along their path, and behind them over an edge. */
	@Unique
	private final Map<UUID, Long2LongOpenHashMap> outercraft$kept = new HashMap<>();

	/**
	 * How long, in ticks, chunks sent ahead of a player stay sent after they were last foreseen. Crossing
	 * into a face's map, the server's idea of how the player moves is for a moment still in the old
	 * map's axes, or the jump between the maps; the ground ahead must not be dropped and sent again then.
	 */
	@Unique
	private static final long KEEP_AHEAD = 100;
	/** How long, in ticks, what a player over an edge no longer sees stays sent, and how many chunks at most are then let go of a tick. */
	@Unique
	private static final long KEEP_BEHIND = 300;
	@Unique
	private static final int LET_GO_PER_TICK = 24;

	/**
	 * Of the chunks waiting to be saved and let go of over the game's 2000, one in so many go in each tick though it has no time left, and at least so
	 * many. (A share of them, not a number alone: on a server that never has time left, more come than any number, and all of them stay in memory.)
	 */
	@Unique
	private static final int LET_GO_SHARE = 20, LET_GO_AT_LEAST = 50;

	/**
	 * The game saves and lets go of chunks in what time a tick has left, but of more than 2000 waiting, those over that at once.
	 * Leaving a planet (through a portal, or killed on it) lets go of several faces', each with the half-made ones round it: 5000 and
	 * more, and until 2026-12-24 one tick took up to a second over them. They go in the next second or two instead, a bit in each tick.
	 */
	@ModifyExpressionValue(method = "processUnloads", at = @At(value = "INVOKE", target = "Ljava/lang/Math;max(II)I"))
	private int outercraft$letGoABitAtATime(int over) {
		return UniverseDimension.is(level) || NetherLayers.is(level) ? Math.min(over, Math.max(LET_GO_AT_LEAST, over / LET_GO_SHARE)) : over;
	}

	/** When a player leaves (their view is replaced by a non-composite one), let the extra chunks unload. */
	@Inject(method = "applyChunkTrackingView", at = @At("HEAD"))
	private void outercraft$releaseOnReplace(ServerPlayer player, ChunkTrackingView next, CallbackInfo ci) {
		if (player.level() == level && !(next instanceof CompositeTrackingView)) {
			outercraft$tickets.release(level, player.getUUID());
			outercraft$kept.remove(player.getUUID());
			outercraft$seen.remove(player.getUUID());
		}
	}

	/** So the tickets round players can tell which chunks are worth having (see {@code PlayerTicketTrackerMixin}). */
	@Inject(method = "<init>", at = @At("TAIL"))
	private void outercraft$tellTheTickets(CallbackInfo ci) {
		((TicketsOf) ((ChunkMap) (Object) this).getDistanceManager()).outercraft$setLevel(level);
	}
}
