package dev.outercraft.tracking;

import java.util.function.Consumer;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.level.ChunkPos;

/**
 * The set of chunks one player is sent: the normal circle around them plus the nearby chunks of
 * neighbouring faces. Vanilla code asks {@link #contains} to decide who receives block changes and
 * entities, so everything in the extra set stays live, not just a snapshot.
 */
public record CompositeTrackingView(ChunkTrackingView.Positioned primary, LongSet extra) implements ChunkTrackingView {
	@Override
	public boolean contains(int chunkX, int chunkZ, boolean includeNeighbors) {
		return primary.contains(chunkX, chunkZ, includeNeighbors) || extra.contains(ChunkPos.pack(chunkX, chunkZ));
	}

	@Override
	public void forEach(Consumer<ChunkPos> consumer) {
		primary.forEach(consumer);
		extra.forEach(packed -> {
			ChunkPos pos = ChunkPos.unpack(packed);

			if (!primary.contains(pos.x(), pos.z(), true)) {
				consumer.accept(pos);
			}
		});
	}

	/** Every chunk in a view, packed. */
	public static LongSet chunksOf(ChunkTrackingView view) {
		LongSet set = new LongOpenHashSet();
		view.forEach(pos -> set.add(pos.pack()));
		return set;
	}
}
