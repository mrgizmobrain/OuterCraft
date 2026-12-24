package dev.outercraft.tracking;

import java.util.function.Consumer;
import java.util.function.LongPredicate;

import org.jspecify.annotations.Nullable;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.level.ChunkPos;

import dev.outercraft.universe.Universe;

/**
 * The set of chunks one player is sent: the normal circle around them, less the chunks in it not worth having
 * ({@link BlockColumns}), plus the nearby chunks of neighboring faces. Vanilla code asks {@link #contains} to decide who
 * receives block changes and entities, so everything in the extra set stays live, not just a snapshot.
 */
public final class CompositeTrackingView implements ChunkTrackingView {
	/** How many chunks a circle's middle may be from the last one's and still be in the same map. */
	public static final int SAME_MAP = 64;

	private final Positioned primary;
	private final LongSet extra;
	/** All of them, packed. */
	private final LongSet all;
	/** Which chunks past the faces' edges had been found to hold blocks ({@link BlockColumns#version}). */
	private final int built = BlockColumns.version();

	/**
	 * @param universe where the circle's chunks not worth having are left out by; null to leave none out
	 * @param built the chunks past a face's edge found to hold blocks, and those beside them
	 */
	public CompositeTrackingView(Positioned primary, LongSet extra, @Nullable Universe universe, LongPredicate built) {
		this.primary = primary;
		this.extra = extra;
		LongOpenHashSet chunks = new LongOpenHashSet(extra);
		ChunkPos center = primary.center();
		primary.forEach(pos -> {
			if (universe == null || BlockColumns.wanted(universe, pos.x(), pos.z(), Math.max(Math.abs(pos.x() - center.x()), Math.abs(pos.z() - center.z())), built)) {
				chunks.add(pos.pack());
			}
		});
		all = chunks;
	}

	public Positioned primary() {
		return primary;
	}

	public LongSet extra() {
		return extra;
	}

	/** Every chunk in it, packed. Not to be changed. */
	public LongSet all() {
		return all;
	}

	/** Whether it is still what a player with this circle and these extra chunks sees (their universe being the same). */
	public boolean is(Positioned circle, LongSet others) {
		return built == BlockColumns.version() && primary.equals(circle) && (extra == others || extra.equals(others));
	}

	@Override
	public boolean contains(int chunkX, int chunkZ, boolean includeNeighbors) {
		long key = ChunkPos.pack(chunkX, chunkZ);
		return all.contains(key) && (includeNeighbors || primary.contains(chunkX, chunkZ, false) || extra.contains(key));
	}

	@Override
	public void forEach(Consumer<ChunkPos> consumer) {
		all.forEach(packed -> consumer.accept(ChunkPos.unpack(packed)));
	}

	/** Every chunk in a view, packed. */
	public static LongSet chunksOf(ChunkTrackingView view) {
		if (view instanceof CompositeTrackingView composite) {
			return composite.all;
		}

		LongSet set = new LongOpenHashSet();
		view.forEach(pos -> set.add(pos.pack()));
		return set;
	}
}
