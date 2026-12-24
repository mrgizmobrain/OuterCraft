package dev.outercraft.tracking;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongPredicate;
import java.util.function.LongToDoubleFunction;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

import dev.outercraft.OuterCraft;

/**
 * The tickets that keep what players see of other maps (a neighboring face, the ground under someone in space) loaded, and near
 * them going on, in one level.
 *
 * <p>The game keeps one ticket of a kind on a chunk however many ask for it, so they are counted here: one player walking away does
 * not let go of what another is still looking at. And the chunks are asked for a few at a time, nearest first, as the game does
 * those round a player: a whole body's at once, in no order, kept the ground a player stood on waiting among them.
 */
public final class ViewTickets {
	/** What a player should have, what of it has been asked for, and what is still to be, nearest first. */
	private static final class Held {
		private LongSet wanted = LongSet.of(), ticking = LongSet.of();
		private final LongOpenHashSet asked = new LongOpenHashSet();
		private final LongArrayList loading = new LongArrayList();
		private LongArrayList waiting = new LongArrayList();
		private int next;
	}

	/** So near its own chunk's level that the chunk ticks, if the kind of ticket has it tick; as the game's own for a player's chunks. */
	private static final int RADIUS = 2;
	/** At most this many asked for and not there yet: as long as the player's own map is still loading round them, and after. */
	private static final int LOADING_BESIDE = 8, LOADING = 48;

	private final Map<UUID, Held> held = new HashMap<>();
	private final Long2IntOpenHashMap loaded = new Long2IntOpenHashMap(), ticking = new Long2IntOpenHashMap();

	/** Whether a chunk is held for a player already. */
	public LongPredicate heldFor(UUID player) {
		Held now = held.get(player);
		return now == null ? chunk -> false : now.asked::contains;
	}

	/**
	 * Has these chunks kept loaded for a player, and these of them ticking, and no others. The sets are kept: not to be changed after.
	 *
	 * @param distance how far a chunk is from the player: the nearest are asked for first
	 */
	public void hold(ServerLevel level, UUID player, LongSet load, LongSet tick, LongToDoubleFunction distance) {
		Held now = held.computeIfAbsent(player, p -> new Held());
		now.wanted = load;
		LongArrayList waiting = new LongArrayList();

		for (LongIterator it = load.iterator(); it.hasNext();) {
			long chunk = it.nextLong();

			if (now.asked.contains(chunk)) {
				continue;
			}

			if (level.getChunkSource().getChunkNow(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) != null) {
				// There already: held at once, or it could be let go of before its turn.
				ask(level, now, chunk);
			} else {
				waiting.add(chunk);
			}
		}

		for (LongIterator it = now.asked.iterator(); it.hasNext();) {
			long chunk = it.nextLong();

			if (!load.contains(chunk)) {
				it.remove();
				count(level, OuterCraft.FOREIGN_VIEW_TICKET, loaded, chunk, -1);
			}
		}

		now.loading.removeIf(chunk -> !load.contains(chunk));
		Long2IntOpenHashMap order = new Long2IntOpenHashMap(waiting.size());
		waiting.forEach(chunk -> order.put(chunk, (int) (distance.applyAsDouble(chunk) * 16)));
		waiting.sort((a, b) -> Integer.compare(order.get(a), order.get(b)));
		now.waiting = waiting;
		now.next = 0;

		// (The new ones first, so nothing stops in between.)
		for (LongIterator it = tick.iterator(); it.hasNext();) {
			long chunk = it.nextLong();

			if (!now.ticking.contains(chunk)) {
				count(level, OuterCraft.FOREIGN_TICKING_TICKET, ticking, chunk, 1);
			}
		}

		for (LongIterator it = now.ticking.iterator(); it.hasNext();) {
			long chunk = it.nextLong();

			if (!tick.contains(chunk)) {
				count(level, OuterCraft.FOREIGN_TICKING_TICKET, ticking, chunk, -1);
			}
		}

		now.ticking = tick;
	}

	/** Each tick, some more asked for. */
	public void tick(ServerLevel level, UUID player, LongSet all) {
		Held now = held.get(player);

		if (now == null || now.next >= now.waiting.size() && now.loading.isEmpty()) {
			return;
		}

		LongPredicate there = chunk -> level.getChunkSource().getChunkNow(ChunkPos.getX(chunk), ChunkPos.getZ(chunk)) != null;
		now.loading.removeIf(there);

		if (now.next < now.waiting.size()) {
			boolean ownThere = true;

			for (LongIterator it = all.iterator(); ownThere && it.hasNext();) {
				long chunk = it.nextLong();
				ownThere = now.wanted.contains(chunk) || there.test(chunk);
			}

			for (int most = ownThere ? LOADING : LOADING_BESIDE; now.next < now.waiting.size() && now.loading.size() < most;) {
				long chunk = now.waiting.getLong(now.next++);
				ask(level, now, chunk);
				now.loading.add(chunk);
			}
		}
	}

	/** Lets go of all that is held for a player. */
	public void release(ServerLevel level, UUID player) {
		hold(level, player, LongSet.of(), LongSet.of(), chunk -> 0);
		held.remove(player);
	}

	private void ask(ServerLevel level, Held now, long chunk) {
		if (now.asked.add(chunk)) {
			count(level, OuterCraft.FOREIGN_VIEW_TICKET, loaded, chunk, 1);
		}
	}

	private static void count(ServerLevel level, TicketType type, Long2IntOpenHashMap counts, long chunk, int more) {
		int before = counts.addTo(chunk, more);

		if (before == 0 && more > 0) {
			level.getChunkSource().addTicketWithRadius(type, ChunkPos.unpack(chunk), RADIUS);
		} else if (before == 1 && more < 0) {
			counts.remove(chunk);
			level.getChunkSource().removeTicketWithRadius(type, ChunkPos.unpack(chunk), RADIUS);
		}
	}
}
